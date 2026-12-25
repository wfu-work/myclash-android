package engine

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/netip"
	"os"
	"path/filepath"
	"runtime/debug"
	"runtime/metrics"
	"slices"
	"sort"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"github.com/metacubex/mihomo/adapter/outboundgroup"
	"github.com/metacubex/mihomo/common/utils"
	"github.com/metacubex/mihomo/component/process"
	"github.com/metacubex/mihomo/config"
	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/hub/executor"
	"github.com/metacubex/mihomo/listener"
	LC "github.com/metacubex/mihomo/listener/config"
	"github.com/metacubex/mihomo/listener/mixed"
	"github.com/metacubex/mihomo/listener/socks"
	"github.com/metacubex/mihomo/log"
	"github.com/metacubex/mihomo/tunnel"
	"github.com/metacubex/mihomo/tunnel/statistic"

	"myclashcore/profile"
	"myclashcore/vault"
)

const (
	delayTestURL     = "https://www.gstatic.com/generate_204"
	delayConcurrency = 6
	delayTimeout     = 5 * time.Second
	maxCoreLogs      = 100
)

type StartOptions struct {
	HostManaged bool   `json:"hostManaged"`
	TunEnabled  bool   `json:"tunEnabled"`
	TunFd       int    `json:"tunFd"`
	TunMTU      int    `json:"tunMtu"`
	AllowIPv6   bool   `json:"allowIpv6"`
	MixedPort   int    `json:"mixedPort"`
	Mode        string `json:"mode"`
}

type ActionRequest struct {
	RequestID   int64  `json:"requestId,omitempty"`
	Type        string `json:"type"`
	Mode        string `json:"mode,omitempty"`
	GroupName   string `json:"groupName,omitempty"`
	NodeName    string `json:"nodeName,omitempty"`
	ProfileID   string `json:"profileId,omitempty"`
	Name        string `json:"name,omitempty"`
	URL         string `json:"url,omitempty"`
	YAMLContent string `json:"yamlContent,omitempty"`
	ConnID      string `json:"connectionId,omitempty"`
}

type ProfileWire struct {
	ID                string `json:"id"`
	Name              string `json:"name"`
	URL               string `json:"url"`
	IsRemote          bool   `json:"isRemote"`
	UpdatedAtEpochMs  int64  `json:"updatedAtEpochMs"`
	UsedUploadBytes   int64  `json:"usedUploadBytes"`
	UsedDownloadBytes int64  `json:"usedDownloadBytes"`
	TotalQuotaBytes   int64  `json:"totalQuotaBytes"`
	ExpireEpochSec    int64  `json:"expireEpochSec"`
	ProxyCount        int    `json:"proxyCount"`
	GroupCount        int    `json:"groupCount"`
	RuleCount         int    `json:"ruleCount"`
	LastError         string `json:"lastError"`
}

type NodeWire struct {
	Name       string  `json:"name"`
	Protocol   string  `json:"protocol"`
	RegionCode string  `json:"regionCode"`
	CityLabel  string  `json:"cityLabel"`
	Latitude   float32 `json:"latitude"`
	Longitude  float32 `json:"longitude"`
	DelayMs    int     `json:"delayMs"`
	IsFavorite bool    `json:"isFavorite"`
}

type GroupWire struct {
	Name         string     `json:"name"`
	Type         string     `json:"type"`
	SelectedNode string     `json:"selectedNode"`
	Nodes        []NodeWire `json:"nodes"`
	IsTesting    bool       `json:"isTesting"`
}

type ConnectionWire struct {
	ID              string   `json:"id"`
	Network         string   `json:"network"`
	SourceIPPort    string   `json:"sourceIpPort"`
	Host            string   `json:"host"`
	DestinationPort int      `json:"destinationPort"`
	DestinationIP   string   `json:"destinationIp"`
	Rule            string   `json:"rule"`
	Chains          []string `json:"chains"`
	UploadBytes     int64    `json:"uploadBytes"`
	DownloadBytes   int64    `json:"downloadBytes"`
	StartEpochMs    int64    `json:"startEpochMs"`
	UID             int      `json:"uid"`
}

type LogWire struct {
	ID          int64  `json:"id"`
	TimestampMs int64  `json:"timestampMs"`
	Level       string `json:"level"`
	Category    string `json:"category"`
	Message     string `json:"message"`
}

type CoreSnapshot struct {
	Running         bool             `json:"running"`
	TunActive       bool             `json:"tunActive"`
	ActiveProfileID string           `json:"activeProfileId"`
	Profiles        []ProfileWire    `json:"profiles"`
	ProxyGroups     []GroupWire      `json:"proxyGroups"`
	Connections     []ConnectionWire `json:"connections"`
	Logs            []LogWire        `json:"logs"`
	VaultLocked     bool             `json:"vaultLocked"`
	ErrorBanner     string           `json:"errorBanner"`
	GoHeapBytes     int64            `json:"goHeapBytes"`
}

type cachedProfileGroups struct {
	profileID   string
	updatedAtMs int64
	groupNames  []string
	index       *profile.GroupIndex
}

type activeCore struct {
	cfg *config.Config
	tcp *mixed.Listener
	udp *socks.UDPListener
}

type Manager struct {
	mu              sync.RWMutex
	workDir         string
	vault           *vault.Vault
	state           vault.State
	running         bool
	tunActive       bool
	screenSuspended atomic.Bool
	lastOpts        StartOptions
	applied         *activeCore
	delays          map[string]int
	testingGroup    string
	delayCancel     context.CancelFunc
	delayJobs       sync.WaitGroup
	logs            logBuffer
	logSeq          atomic.Int64
	errorBanner     string
	httpTransport   http.RoundTripper
	logSubOnce      sync.Once
	groupCache      cachedProfileGroups
	downloads       map[int64]*download
}

var defaultManager = NewManager()

func Default() *Manager {
	return defaultManager
}

func NewManager() *Manager {
	installMihomoHooks()
	return &Manager{
		delays:    make(map[string]int),
		downloads: make(map[int64]*download),
	}
}

func (m *Manager) SetHTTPTransportForTest(rt http.RoundTripper) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.httpTransport = rt
}

func (m *Manager) Init(workDir string, rawKey32 []byte) error {
	if err := os.MkdirAll(filepath.Join(workDir, "cache"), 0o700); err != nil {
		return err
	}
	C.SetHomeDir(workDir)
	tunnel.SetFindProcessMode(process.FindProcessAlways)

	v, err := vault.New(workDir, rawKey32)
	if err != nil {
		return err
	}
	st, loadErr := v.Load()

	m.mu.Lock()
	m.workDir = workDir
	m.vault = v
	m.state = st
	if loadErr != nil {
		m.errorBanner = loadErr.Error()
		m.appendLogLocked("ERROR", "profile", loadErr.Error())
	} else {
		m.errorBanner = ""
		m.appendLogLocked("INFO", "core", "Mihomo v1.19.36 内核工作区已初始化")
	}
	m.mu.Unlock()

	m.subscribeCoreLogs()
	if loadErr != nil {
		return loadErr
	}
	return nil
}

func (m *Manager) subscribeCoreLogs() {
	m.logSubOnce.Do(func() {
		sub := log.Subscribe()
		go func() {
			for item := range sub {
				msg := strings.TrimSpace(item.Payload)
				if msg == "" {
					continue
				}
				level := strings.ToUpper(item.LogLevel.String())
				cat := "core"
				switch {
				case strings.Contains(msg, "[TCP]") || strings.Contains(msg, "[UDP]") || strings.Contains(msg, "[DNS]"):
					cat = "connection"
				case strings.Contains(msg, "proxy") || strings.Contains(msg, "Outbound"):
					cat = "proxy"
				}
				m.mu.Lock()
				m.appendLogLocked(level, cat, msg)
				m.mu.Unlock()
			}
		}()
	})
}

func (m *Manager) Start(opts StartOptions) error {
	tunFdTransferred := false
	defer func() {
		if !tunFdTransferred && opts.TunEnabled && opts.TunFd > 0 {
			_ = syscall.Close(opts.TunFd)
		}
	}()

	if opts.TunEnabled && opts.TunFd <= 0 {
		return errors.New("VPN 虚拟网卡句柄无效")
	}
	m.mu.Lock()
	if m.running {
		m.mu.Unlock()
		return errors.New("代理引擎已在运行")
	}
	active := m.activeStoredProfileLocked()
	if active == nil {
		m.mu.Unlock()
		return errors.New("请先导入并选择一份有效订阅")
	}
	rawYAML := append([]byte(nil), active.RawYAML...)
	choices := copyStringMap(active.Choices)
	m.mu.Unlock()

	sanitized, err := profile.SanitizeYAML(rawYAML, profile.SanitizeOptions{
		Mode:         opts.Mode,
		MixedPort:    opts.MixedPort,
		EnableTunDNS: opts.TunEnabled,
		AllowIPv6:    opts.AllowIPv6,
	})
	if err != nil {
		return err
	}

	cfg, err := executor.ParseWithBytes(sanitized.YAML)
	if err != nil {
		return fmt.Errorf("内核配置解析失败: %w", err)
	}
	cfg.General.FindProcessMode = process.FindProcessAlways

	setTunProtectionActive(opts.TunEnabled)

	if opts.TunEnabled && opts.TunFd > 0 {
		mtu := opts.TunMTU
		if mtu <= 0 {
			mtu = 9000
		}
		dnsHijack := []string{"0.0.0.0:53"}
		var inet6 []netip.Prefix
		if opts.AllowIPv6 {
			dnsHijack = append(dnsHijack, "[::]:53")
			inet6 = []netip.Prefix{netip.MustParsePrefix("fdfe:dcba:9876::1/126")}
		}
		cfg.General.Tun = LC.Tun{
			Enable:              true,
			Stack:               C.TunMixed,
			FileDescriptor:      opts.TunFd,
			MTU:                 uint32(mtu),
			DNSHijack:           dnsHijack,
			Inet4Address:        []netip.Prefix{netip.MustParsePrefix("172.19.0.1/30")},
			Inet6Address:        inet6,
			AutoRoute:           false,
			AutoDetectInterface: false,
		}
	} else {
		cfg.General.Tun = LC.Tun{Enable: false}
	}

	// ReCreateMixed in Mihomo v1.19.36 hides UDP bind errors and can
	// report a closed TCP listener via GetPorts. Own both listeners here.
	addr := fmt.Sprintf("127.0.0.1:%d", cfg.General.MixedPort)
	cfg.General.MixedPort = 0
	core := &activeCore{cfg: cfg}
	statistic.DefaultManager.ResetStatistic()
	tunFdTransferred = true
	executor.ApplyConfig(cfg, true)

	// sing-tun now owns the fd. Never close its raw number a second time.
	if opts.TunEnabled && !listener.GetTunConf().Enable {
		core.shutdown()
		return errors.New("VPN 虚拟网卡监听初始化失败")
	}
	core.tcp, err = mixed.New(addr, tunnel.Tunnel)
	if err == nil {
		core.udp, err = socks.NewUDP(addr, tunnel.Tunnel)
	}
	if err != nil {
		core.shutdown()
		return fmt.Errorf("本地混合端口 %s 启动失败，请更换端口后重试: %w", addr, err)
	}

	applySavedSelections(choices)

	m.mu.Lock()
	m.applied = core
	m.running = true
	m.tunActive = opts.TunEnabled && opts.TunFd > 0
	m.lastOpts = opts
	scopeDesc := "本地混合端口 " + addr
	if m.tunActive {
		scopeDesc = fmt.Sprintf("VPN 虚拟网卡 (sing_tun mixed, MTU=%d)", cfg.General.Tun.MTU)
	}
	m.appendLogLocked("INFO", "core", "已启动代理引擎: "+scopeDesc)
	m.mu.Unlock()
	trimIdleHeap()
	return nil
}

// Explicitly retire parsed adapters instead of leaving finalizers running
// during the next ApplyConfig. Preflight creates real adapters too.
func closeConfig(cfg *config.Config) {
	for _, provider := range cfg.Providers {
		if closer, ok := provider.(interface{ Close() error }); ok {
			_ = closer.Close()
		}
	}
	for _, provider := range cfg.RuleProviders {
		if closer, ok := provider.(interface{ Close() error }); ok {
			_ = closer.Close()
		}
	}
	for _, proxy := range cfg.Proxies {
		_ = proxy.Close()
	}
}

func (core *activeCore) shutdown() {
	tunnel.OnSuspend()
	if core.tcp != nil {
		_ = core.tcp.Close()
	}
	if core.udp != nil {
		_ = core.udp.Close()
	}
	listener.ReCreateTun(LC.Tun{Enable: false}, tunnel.Tunnel)
	closeAllActiveTrackers()
	executor.Shutdown()
	closeConfig(core.cfg)
	setTunProtectionActive(false)
}

func (m *Manager) Stop() error {
	m.mu.Lock()
	m.cancelDelayLocked()
	core := m.applied
	if core == nil {
		m.mu.Unlock()
		return nil
	}
	m.applied = nil
	m.running = false
	m.tunActive = false
	m.mu.Unlock()

	// No new tests can start once running is false. Drain old probes before
	// their adapters are closed or a new configuration takes their place.
	m.delayJobs.Wait()
	core.shutdown()
	m.mu.Lock()
	m.appendLogLocked("INFO", "core", "代理引擎已停止并释放监听资源")
	m.mu.Unlock()
	debug.FreeOSMemory()
	return nil
}

func (m *Manager) Dispatch(req ActionRequest) error {
	switch req.Type {
	case "set_routing_mode":
		return m.SetRoutingMode(req.Mode)
	case "select_proxy":
		return m.SelectProxy(req.GroupName, req.NodeName)
	case "toggle_favorite_node":
		return m.ToggleFavorite(req.NodeName)
	case "test_group_delay":
		return m.TestGroupDelayAsync(req.GroupName)
	case "cancel_delay_test":
		m.CancelDelayTest()
		return nil
	case "begin_download":
		return m.beginDownload(req)
	case "fetch_download":
		return m.fetchDownload(req.RequestID)
	case "commit_download":
		return m.commitDownload(req.RequestID)
	case "cancel_download":
		m.cancelDownload(req.RequestID)
		return nil
	case "import_remote_profile":
		ctx, cancel := context.WithTimeout(context.Background(), 25*time.Second)
		defer cancel()
		return m.ImportRemoteProfile(ctx, req.Name, req.URL)
	case "import_local_profile":
		return m.ImportLocalProfile(req.Name, []byte(req.YAMLContent))
	case "select_active_profile":
		return m.SelectActiveProfile(req.ProfileID)
	case "refresh_profile":
		ctx, cancel := context.WithTimeout(context.Background(), 25*time.Second)
		defer cancel()
		return m.RefreshProfile(ctx, req.ProfileID)
	case "delete_profile":
		return m.DeleteProfile(req.ProfileID)
	case "close_connection":
		m.CloseConnection(req.ConnID)
		return nil
	case "close_all_connections":
		closeAllActiveTrackers()
		m.mu.Lock()
		m.appendLogLocked("INFO", "connection", "已断开全部活动连接")
		m.mu.Unlock()
		return nil
	case "clear_logs":
		m.mu.Lock()
		m.logs = logBuffer{}
		m.mu.Unlock()
		return nil
	case "clear_notice":
		m.mu.Lock()
		if m.vault == nil || !m.vault.IsLocked() {
			m.errorBanner = ""
		}
		m.mu.Unlock()
		return nil
	case "trigger_core_gc":
		m.ForceGC()
		return nil
	default:
		return fmt.Errorf("未知内核动作: %s", req.Type)
	}
}

func (m *Manager) SetRoutingMode(modeStr string) error {
	var tm tunnel.TunnelMode
	if err := tm.UnmarshalText([]byte(strings.ToLower(strings.TrimSpace(modeStr)))); err != nil {
		return errors.New("无效的路由模式")
	}
	tunnel.SetMode(tm)
	m.mu.Lock()
	m.lastOpts.Mode = tm.String()
	m.appendLogLocked("INFO", "proxy", "路由模式切换为: "+tm.String())
	m.mu.Unlock()
	return nil
}

func (m *Manager) SelectProxy(groupName, nodeName string) error {
	if strings.TrimSpace(groupName) == "" || strings.TrimSpace(nodeName) == "" {
		return errors.New("策略组或节点名称不能为空")
	}
	m.mu.Lock()
	running := m.running
	active := m.activeStoredProfileLocked()
	if active == nil {
		m.mu.Unlock()
		return errors.New("未找到当前活跃订阅")
	}
	if active.Choices == nil {
		active.Choices = make(map[string]string)
	}
	active.Choices[groupName] = nodeName
	saveErr := m.saveVaultLocked()
	m.appendLogLocked("INFO", "proxy", fmt.Sprintf("策略组 [%s] 切换节点 -> %s", groupName, nodeName))
	m.mu.Unlock()

	if running {
		proxies := tunnel.Tunnel.Proxies()
		p, ok := proxies[groupName]
		if !ok {
			return fmt.Errorf("未找到策略组 %s", groupName)
		}
		sel, ok := p.Adapter().(*outboundgroup.Selector)
		if !ok {
			return fmt.Errorf("策略组 %s 由内核自动选路，不支持手动指定", groupName)
		}
		if err := sel.Set(nodeName); err != nil {
			return err
		}
	}
	return saveErr
}

func (m *Manager) ToggleFavorite(nodeName string) error {
	nodeName = strings.TrimSpace(nodeName)
	if nodeName == "" {
		return nil
	}
	m.mu.Lock()
	defer m.mu.Unlock()

	idx := -1
	for i, f := range m.state.Favorites {
		if f == nodeName {
			idx = i
			break
		}
	}
	if idx >= 0 {
		m.state.Favorites = append(m.state.Favorites[:idx], m.state.Favorites[idx+1:]...)
	} else {
		m.state.Favorites = append(m.state.Favorites, nodeName)
	}
	return m.saveVaultLocked()
}

func (m *Manager) ImportRemoteProfile(ctx context.Context, customName, rawURL string) error {
	return m.downloadAndApply(ctx, ActionRequest{Name: customName, URL: rawURL})
}

func (m *Manager) ImportLocalProfile(customName string, rawYAML []byte) error {
	if len(rawYAML) == 0 || len(rawYAML) > profile.MaxProfileBytes {
		return errors.New("本地 YAML 文件为空或超过 8 MiB 上限")
	}
	sanitized, err := m.preflightValidateYAML(rawYAML)
	if err != nil {
		return err
	}
	name := strings.TrimSpace(customName)
	if name == "" {
		name = "本地配置"
	}
	sp := vault.StoredProfile{
		ID:          randomTokenHex(8),
		Name:        name,
		Remote:      false,
		UpdatedAtMs: time.Now().UnixMilli(),
		ProxyCount:  sanitized.ProxyCount,
		GroupCount:  sanitized.GroupCount,
		RuleCount:   sanitized.RuleCount,
		RawYAML:     append([]byte(nil), rawYAML...),
		Choices:     make(map[string]string),
	}

	return m.addProfile(sp, "本地", sanitized)
}

func (m *Manager) addProfile(sp vault.StoredProfile, source string, sanitized profile.SanitizedResult) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	next := m.state
	next.Profiles = append(slices.Clip(next.Profiles), sp)
	if next.ActiveProfileID == "" {
		next.ActiveProfileID = sp.ID
	}
	if err := m.commitVaultLocked(next); err != nil {
		return err
	}
	if next.ActiveProfileID == sp.ID {
		m.groupCache = cachedProfileGroups{sp.ID, sp.UpdatedAtMs, sanitized.GroupNames, sanitized.Index}
	}
	m.appendLogLocked("INFO", "profile", fmt.Sprintf("成功导入%s订阅 [%s] (%d 个节点)", source, sp.Name, sp.ProxyCount))
	return nil
}

func (m *Manager) RefreshProfile(ctx context.Context, profileID string) error {
	if profileID == "" {
		return errors.New("未找到指定订阅")
	}
	return m.downloadAndApply(ctx, ActionRequest{ProfileID: profileID})
}

func (m *Manager) SelectActiveProfile(profileID string) error {
	return m.updateProfile(profileID, false, func(next *vault.State, idx int) string {
		next.ActiveProfileID = profileID
		return "已切换当前订阅 -> " + next.Profiles[idx].Name
	})
}

func (m *Manager) DeleteProfile(profileID string) error {
	return m.updateProfile(profileID, true, func(next *vault.State, idx int) string {
		name := next.Profiles[idx].Name
		next.Profiles = slices.Delete(next.Profiles, idx, idx+1)
		if next.ActiveProfileID == profileID {
			next.ActiveProfileID = ""
			if len(next.Profiles) > 0 {
				next.ActiveProfileID = next.Profiles[0].ID
			}
		}
		return "已删除订阅: " + name
	})
}

// The Android controller serializes profile mutations and start/stop. Do not
// publish a new selection if the vault fails to commit it. Never reuse a TUN fd.
func (m *Manager) updateProfile(id string, ignoreMissing bool, edit func(*vault.State, int) string) error {
	m.mu.Lock()
	idx := slices.IndexFunc(m.state.Profiles, func(p vault.StoredProfile) bool { return p.ID == id })
	if idx < 0 {
		m.mu.Unlock()
		if ignoreMissing {
			return nil
		}
		return errors.New("未找到指定订阅")
	}
	next := m.state
	next.Profiles = slices.Clone(m.state.Profiles)
	message := edit(&next, idx)
	affectsActive := m.state.ActiveProfileID == id || next.ActiveProfileID != m.state.ActiveProfileID
	if err := m.commitVaultLocked(next); err != nil {
		m.mu.Unlock()
		return err
	}
	reload := m.running && affectsActive
	opts := m.lastOpts
	if affectsActive {
		m.cancelDelayLocked()
		m.groupCache = cachedProfileGroups{}
		clear(m.delays)
	}
	m.appendLogLocked("INFO", "profile", message)
	m.mu.Unlock()

	if !reload {
		return nil
	}
	if err := m.Stop(); err != nil {
		return err
	}
	if opts.HostManaged || opts.TunEnabled || next.ActiveProfileID == "" {
		return nil
	}
	if err := m.Start(opts); err != nil {
		return fmt.Errorf("新配置未能启动，代理已停止: %w", err)
	}
	return nil
}

func (m *Manager) TestGroupDelayAsync(groupName string) error {
	m.mu.Lock()
	m.cancelDelayLocked()
	if !m.running {
		m.mu.Unlock()
		return errors.New("请先开启连接后再执行节点并发测速")
	}
	ctx, cancel := context.WithCancel(context.Background())
	m.testingGroup = groupName
	m.delayCancel = cancel
	m.delayJobs.Add(1)
	m.appendLogLocked("INFO", "proxy", fmt.Sprintf("开始测速策略组 [%s] (最多 %d 路并发)", groupName, delayConcurrency))
	m.mu.Unlock()

	go m.runGroupDelayTest(ctx, groupName)
	return nil
}

func (m *Manager) runGroupDelayTest(ctx context.Context, groupName string) {
	defer m.delayJobs.Done()
	defer func() {
		m.mu.Lock()
		if ctx.Err() == nil {
			m.cancelDelayLocked()
		}
		m.mu.Unlock()
	}()

	proxies := tunnel.Tunnel.Proxies()
	grp, ok := proxies[groupName]
	if !ok {
		return
	}
	var targets []C.Proxy
	if sel, ok := grp.Adapter().(*outboundgroup.Selector); ok {
		targets = sel.GetProxies(false)
	} else if gb, ok := grp.Adapter().(interface{ GetProxies(bool) []C.Proxy }); ok {
		targets = gb.GetProxies(false)
	}
	if len(targets) == 0 {
		return
	}

	expected, _ := utils.NewUnsignedRanges[uint16]("200-204")
	sem := make(chan struct{}, delayConcurrency)
	var wg sync.WaitGroup

	for _, node := range targets {
		if ctx.Err() != nil {
			break
		}
		node := node
		wg.Add(1)
		go func() {
			defer wg.Done()
			select {
			case sem <- struct{}{}:
			case <-ctx.Done():
				return
			}
			defer func() { <-sem }()

			tCtx, cancel := context.WithTimeout(ctx, delayTimeout)
			defer cancel()

			d, err := node.URLTest(tCtx, delayTestURL, expected)
			if ctx.Err() != nil {
				return
			}
			ms := 0
			if err == nil && d > 0 {
				ms = int(d)
			}
			m.mu.Lock()
			if ctx.Err() == nil {
				m.delays[node.Name()] = ms
			}
			m.mu.Unlock()
		}()
	}
	wg.Wait()
}

func (m *Manager) CancelDelayTest() {
	m.mu.Lock()
	m.cancelDelayLocked()
	m.mu.Unlock()
}

func (m *Manager) cancelDelayLocked() {
	if m.delayCancel != nil {
		m.delayCancel()
		m.delayCancel = nil
	}
	m.testingGroup = ""
}

func (m *Manager) CloseConnection(connID string) {
	if c := statistic.DefaultManager.Get(connID); c != nil {
		_ = c.Close()
	}
}

// Android LinkProperties contains bare IP addresses. Mihomo's UDP client
// splits a host:port, including the brackets around an IPv6 address.
func systemDNSEndpoints(servers []string) []string {
	endpoints := make([]string, 0, len(servers))
	for _, raw := range servers {
		ip, err := netip.ParseAddr(strings.TrimSpace(raw))
		if err != nil || ip.IsUnspecified() || ip.IsMulticast() {
			continue
		}
		addr := netip.AddrPortFrom(ip.Unmap(), 53).String()
		if !slices.Contains(endpoints, addr) {
			endpoints = append(endpoints, addr)
		}
	}
	return endpoints
}

func (m *Manager) NotifyDNSChanged(servers []string) {
	endpoints := systemDNSEndpoints(servers)
	applyPlatformSystemDNS(endpoints)
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.running {
		if len(endpoints) == 0 {
			m.appendLogLocked("INFO", "connection", "物理网络当前没有可用的系统 DNS")
		} else {
			m.appendLogLocked("INFO", "connection", "物理网络更新，已刷新系统 DNS 与解析缓存")
		}
	}
}

func (m *Manager) SetSuspended(suspended bool) {
	m.screenSuspended.Store(suspended)
	if suspended {
		// Cancel active background delay probes on screen-off to save power,
		// while keeping Mihomo's data-plane tunnel Running so background apps stay online.
		m.CancelDelayTest()
		trimIdleHeap()
	}
}

// Return large unused spans left by YAML parsing. Avoid forced collections
// on ordinary screen transitions and never run a periodic GC timer.
func trimIdleHeap() {
	samples := []metrics.Sample{{Name: "/memory/classes/heap/free:bytes"}}
	metrics.Read(samples)
	if samples[0].Value.Kind() == metrics.KindUint64 && samples[0].Value.Uint64() >= 8<<20 {
		debug.FreeOSMemory()
	}
}

func (m *Manager) ForceGC() {
	debug.FreeOSMemory()
	m.mu.Lock()
	m.appendLogLocked("INFO", "core", "已执行 Go 运行时垃圾回收并向系统归还空闲内存")
	m.mu.Unlock()
}

func (m *Manager) QueryTrafficNowPacked() int64 {
	m.mu.RLock()
	running := m.running
	m.mu.RUnlock()
	if !running {
		return 0
	}
	up, down := statistic.DefaultManager.Now()
	return PackTraffic(up, down)
}

// RuntimeStats avoids building a full snapshot when no UI is observing.
// Totals remain available for a final sample after Stop, until the next Start.
func (m *Manager) RuntimeStats() (running, tunActive bool, uploaded, downloaded int64) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	uploaded, downloaded = statistic.DefaultManager.Total()
	return m.running, m.tunActive, uploaded, downloaded
}

func (m *Manager) SnapshotJSON() ([]byte, error) {
	m.mu.RLock()
	running := m.running
	tunActive := m.tunActive
	activeID := m.state.ActiveProfileID
	favSet := make(map[string]bool, len(m.state.Favorites))
	for _, f := range m.state.Favorites {
		favSet[f] = true
	}
	delaysCopy := make(map[string]int, len(m.delays))
	for k, v := range m.delays {
		delaysCopy[k] = v
	}
	testingGroup := m.testingGroup
	profilesWire := make([]ProfileWire, 0, len(m.state.Profiles))
	var activeStored *vault.StoredProfile
	for i := range m.state.Profiles {
		p := m.state.Profiles[i]
		if p.ID == activeID || (activeID == "" && i == 0) {
			cp := p
			activeStored = &cp
			activeID = p.ID
		}
		profilesWire = append(profilesWire, ProfileWire{
			ID:                p.ID,
			Name:              p.Name,
			URL:               p.URL,
			IsRemote:          p.Remote,
			UpdatedAtEpochMs:  p.UpdatedAtMs,
			UsedUploadBytes:   p.Upload,
			UsedDownloadBytes: p.Download,
			TotalQuotaBytes:   p.Total,
			ExpireEpochSec:    p.Expire,
			ProxyCount:        p.ProxyCount,
			GroupCount:        p.GroupCount,
			RuleCount:         p.RuleCount,
			LastError:         p.LastError,
		})
	}
	logsCopy := m.logs.snapshot()
	vaultLocked := m.vault != nil && m.vault.IsLocked()
	errBanner := m.errorBanner
	m.mu.RUnlock()

	groups := []GroupWire{}
	if activeStored != nil {
		meta := m.cachedProfileMetadata(activeStored)
		if running {
			groups = buildLiveGroups(meta.groupNames, favSet, delaysCopy, testingGroup)
		} else {
			groups = buildStaticGroups(meta.index, activeStored.Choices, favSet, delaysCopy)
		}
	}

	conns := []ConnectionWire{}
	if running {
		conns = liveConnections()
	}

	out := CoreSnapshot{
		Running:         running,
		TunActive:       tunActive,
		ActiveProfileID: activeID,
		Profiles:        profilesWire,
		ProxyGroups:     groups,
		Connections:     conns,
		Logs:            logsCopy,
		VaultLocked:     vaultLocked,
		ErrorBanner:     errBanner,
		GoHeapBytes:     readHeapBytesLockFree(),
	}
	return json.Marshal(out)
}

func readHeapBytesLockFree() int64 {
	samples := []metrics.Sample{{Name: "/memory/classes/heap/objects:bytes"}}
	metrics.Read(samples)
	if samples[0].Value.Kind() == metrics.KindUint64 {
		return int64(samples[0].Value.Uint64())
	}
	return 0
}

func (m *Manager) cachedProfileMetadata(sp *vault.StoredProfile) cachedProfileGroups {
	m.mu.RLock()
	cached := m.groupCache
	m.mu.RUnlock()
	if cached.profileID == sp.ID && cached.updatedAtMs == sp.UpdatedAtMs && cached.index != nil {
		return cached
	}
	sanitized, err := profile.SanitizeYAML(sp.RawYAML, profile.SanitizeOptions{Mode: "rule", MixedPort: 7890})
	if err != nil {
		return cachedProfileGroups{}
	}
	cached = cachedProfileGroups{sp.ID, sp.UpdatedAtMs, sanitized.GroupNames, sanitized.Index}
	m.mu.Lock()
	if m.state.ActiveProfileID == sp.ID {
		m.groupCache = cached
	}
	m.mu.Unlock()
	return cached
}

func (m *Manager) preflightValidateYAML(rawYAML []byte) (profile.SanitizedResult, error) {
	sanitized, err := profile.SanitizeYAML(rawYAML, profile.SanitizeOptions{
		Mode:         "rule",
		MixedPort:    7890,
		EnableTunDNS: false,
		AllowIPv6:    false,
	})
	if err != nil {
		return profile.SanitizedResult{}, err
	}
	return sanitized, validateParsed(sanitized)
}

// Mihomo parsing creates real adapters and must be serialized with ApplyConfig.
func validateParsed(sanitized profile.SanitizedResult) error {
	cfg, err := executor.ParseWithBytes(sanitized.YAML)
	if err != nil {
		return fmt.Errorf("内核配置预检未通过: %w", err)
	}
	closeConfig(cfg)
	return nil
}

func (m *Manager) recordProfileError(profileID, msg string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	for i := range m.state.Profiles {
		if m.state.Profiles[i].ID == profileID {
			m.state.Profiles[i].LastError = msg
			break
		}
	}
	m.appendLogLocked("WARN", "profile", "订阅刷新失败，已保留上一可用修订: "+msg)
	_ = m.saveVaultLocked()
}

func (m *Manager) activeStoredProfileLocked() *vault.StoredProfile {
	if len(m.state.Profiles) == 0 {
		return nil
	}
	for i := range m.state.Profiles {
		if m.state.Profiles[i].ID == m.state.ActiveProfileID {
			return &m.state.Profiles[i]
		}
	}
	m.state.ActiveProfileID = m.state.Profiles[0].ID
	return &m.state.Profiles[0]
}

func (m *Manager) saveVaultLocked() error {
	return m.commitVaultLocked(m.state)
}

func (m *Manager) commitVaultLocked(next vault.State) error {
	if m.vault == nil {
		return errors.New("配置库尚未初始化")
	}
	if err := m.vault.Save(next); err != nil {
		m.errorBanner = err.Error()
		return err
	}
	m.state = next
	return nil
}

func (m *Manager) appendLogLocked(level, category, message string) {
	entry := LogWire{
		ID:          m.logSeq.Add(1),
		TimestampMs: time.Now().UnixMilli(),
		Level:       level,
		Category:    category,
		Message:     message,
	}
	m.logs.push(entry)
}

func applySavedSelections(choices map[string]string) {
	if len(choices) == 0 {
		return
	}
	proxies := tunnel.Tunnel.Proxies()
	for grp, node := range choices {
		if p, ok := proxies[grp]; ok {
			if sel, ok := p.Adapter().(*outboundgroup.Selector); ok {
				_ = sel.Set(node)
			}
		}
	}
}

func closeAllActiveTrackers() {
	var list []statistic.Tracker
	statistic.DefaultManager.Range(func(c statistic.Tracker) bool {
		list = append(list, c)
		return true
	})
	for _, c := range list {
		_ = c.Close()
	}
}

func buildLiveGroups(orderedNames []string, favs map[string]bool, delays map[string]int, testingGroup string) []GroupWire {
	proxies := tunnel.Tunnel.Proxies()
	seen := make(map[string]bool)
	out := []GroupWire{}

	appendGroup := func(name string) {
		p, ok := proxies[name]
		if !ok || seen[name] {
			return
		}
		gb, ok := p.Adapter().(interface {
			GetProxies(bool) []C.Proxy
			Now() string
		})
		if !ok {
			return
		}
		seen[name] = true
		rawNodes := gb.GetProxies(false)
		nodes := make([]NodeWire, 0, len(rawNodes))
		for _, n := range rawNodes {
			geo := profile.InferRegionGeo(n.Name())
			d, hasDelay := delays[n.Name()]
			if !hasDelay {
				if last := n.LastDelayForTestUrl(delayTestURL); last > 0 && last != 65535 {
					d = int(last)
				} else {
					d = -1
				}
			}
			nodes = append(nodes, NodeWire{
				Name:       n.Name(),
				Protocol:   n.Type().String(),
				RegionCode: geo.RegionCode,
				CityLabel:  geo.CityLabel,
				Latitude:   geo.Latitude,
				Longitude:  geo.Longitude,
				DelayMs:    d,
				IsFavorite: favs[n.Name()],
			})
		}
		out = append(out, GroupWire{
			Name:         name,
			Type:         p.Type().String(),
			SelectedNode: gb.Now(),
			Nodes:        nodes,
			IsTesting:    testingGroup == name,
		})
	}

	for _, name := range orderedNames {
		appendGroup(name)
	}
	var extras []string
	for name := range proxies {
		if !seen[name] && name != "GLOBAL" {
			extras = append(extras, name)
		}
	}
	sort.Strings(extras)
	for _, name := range extras {
		appendGroup(name)
	}
	return out
}

func buildStaticGroups(idx *profile.GroupIndex, choices map[string]string, favs map[string]bool, delays map[string]int) []GroupWire {
	if idx == nil {
		return []GroupWire{}
	}
	out := make([]GroupWire, 0, len(idx.Groups))
	for _, spec := range idx.Groups {
		gName, gType := spec.Name, spec.Type
		memberNames := spec.Members
		if spec.IncludeAll {
			memberNames = append(slices.Clip(memberNames), idx.Names...)
		}
		nodes := make([]NodeWire, 0, len(memberNames))
		for _, mn := range memberNames {
			proto := idx.Protocols[mn]
			if proto == "" {
				proto = "GROUP"
			}
			geo := profile.InferRegionGeo(mn)
			d, ok := delays[mn]
			if !ok {
				d = -1
			}
			nodes = append(nodes, NodeWire{
				Name:       mn,
				Protocol:   proto,
				RegionCode: geo.RegionCode,
				CityLabel:  geo.CityLabel,
				Latitude:   geo.Latitude,
				Longitude:  geo.Longitude,
				DelayMs:    d,
				IsFavorite: favs[mn],
			})
		}
		selected := choices[gName]
		if selected == "" && len(nodes) > 0 {
			selected = nodes[0].Name
		}
		displayType := "Selector"
		if !strings.EqualFold(gType, "select") && gType != "" {
			displayType = gType
		}
		out = append(out, GroupWire{
			Name:         gName,
			Type:         displayType,
			SelectedNode: selected,
			Nodes:        nodes,
			IsTesting:    false,
		})
	}
	return out
}

func randomTokenHex(numBytes int) string {
	b := make([]byte, numBytes)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}

func copyStringMap(src map[string]string) map[string]string {
	if len(src) == 0 {
		return nil
	}
	dst := make(map[string]string, len(src))
	for k, v := range src {
		dst[k] = v
	}
	return dst
}
