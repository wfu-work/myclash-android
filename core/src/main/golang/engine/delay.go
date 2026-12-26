package engine

import (
	"context"
	"errors"
	"fmt"
	"net"
	"slices"
	"strings"
	"sync"
	"time"

	"github.com/metacubex/mihomo/adapter/outboundgroup"
	"github.com/metacubex/mihomo/common/utils"
	"github.com/metacubex/mihomo/config"
	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/hub/executor"
	"github.com/metacubex/mihomo/tunnel"

	"myclashcore/profile"
	"myclashcore/vault"
)

const (
	delayTestURL     = "https://www.gstatic.com/generate_204"
	delayConcurrency = 3
	delayTimeout     = 5 * time.Second
	retryConcurrency = 2
	retryTimeout     = 12 * time.Second
	probeStagger     = 200 * time.Millisecond

	// Wire values shared with ProxyNodeModel. Positive values are milliseconds.
	delayRetrying   = -4
	delayPending    = -3
	delayTimedOut   = -2
	delayUnmeasured = -1
	delayFailed     = 0
)

func (m *Manager) TestGroupDelayAsync(groupName string) error {
	return m.testGroupDelayAsync(groupName, delayTestURL)
}

func (m *Manager) testGroupDelayAsync(groupName, testURL string) error {
	m.lifecycle.Lock()
	defer m.lifecycle.Unlock()
	m.CancelDelayTest()
	m.delayJobs.Wait()

	m.mu.Lock()
	active := m.activeStoredProfileLocked()
	if active == nil {
		m.mu.Unlock()
		return errors.New("请先导入并选择一份有效订阅")
	}
	core := m.applied
	sp := *active // RawYAML is immutable and replaced on refresh.
	sp.Choices = copyStringMap(active.Choices)
	ctx, cancel := context.WithCancel(context.Background())
	m.delayCancel = cancel
	m.mu.Unlock()

	var cfg *config.Config
	var preview cachedProfileGroups
	if core != nil {
		cfg = core.cfg
	} else {
		var err error
		cfg, preview, err = parseProbeConfig(sp)
		if err != nil {
			m.CancelDelayTest()
			return fmt.Errorf("无法加载测速节点: %w", err)
		}
	}

	targets := delayTargets(cfg, groupName)
	m.mu.Lock()
	if canceled := ctx.Err() != nil; canceled || len(targets) == 0 {
		m.cancelDelayLocked()
		m.mu.Unlock()
		if core == nil {
			closeConfig(cfg)
		}
		if canceled {
			return nil
		}
		return errors.New("当前分组没有可测速的节点")
	}
	if core == nil {
		m.groupCache = preview
	}
	m.testingGroup = groupName
	m.pendingDelays = make(map[string]int, len(targets))
	for _, node := range targets {
		m.pendingDelays[node.Name()] = delayPending
	}
	m.appendLogLocked("INFO", "proxy", fmt.Sprintf("开始测速策略组 [%s] (最多 %d 路并发)", groupName, delayConcurrency))
	m.mu.Unlock()

	m.delayJobs.Go(func() {
		defer m.CancelDelayTest()
		if core == nil {
			defer closeConfig(cfg)
			if hasChainedProxies(cfg) {
				// dialer-proxy looks up its next hop in Mihomo's registry.
				// Start/Stop drain this job before changing the registry.
				old, providers := tunnel.UpdateProxies(cfg.Proxies, cfg.Providers)
				defer tunnel.UpdateProxies(old, providers)
			}
		}
		m.runGroupDelayTest(ctx, targets, testURL)
	})
	return nil
}

func delayTargets(cfg *config.Config, groupName string) []C.Proxy {
	proxy := cfg.Proxies[groupName]
	if proxy == nil {
		return nil
	}
	group, ok := proxy.Adapter().(outboundgroup.ProxyGroup)
	if !ok {
		return nil
	}
	targets := group.Proxies()
	// Mihomo returns a direct fallback for an empty provider. Do not report
	// a direct measurement as a working proxy.
	if len(targets) == 1 && targets[0].Type() == C.Compatible {
		return nil
	}
	return targets
}

// Parse on the serialized control path, just like import preflight. Never
// apply this configuration, start listeners or schedule provider updates.
func parseProbeConfig(sp vault.StoredProfile) (*config.Config, cachedProfileGroups, error) {
	data, err := profile.SanitizeYAML(sp.RawYAML, profile.SanitizeOptions{ProxiesOnly: true})
	if err != nil {
		return nil, cachedProfileGroups{}, err
	}
	cfg, err := executor.ParseWithBytes(data.YAML)
	if err != nil {
		return nil, cachedProfileGroups{}, err
	}
	applySavedSelections(cfg.Proxies, sp.Choices)
	// Resolve filters and inline providers for the disconnected preview. Keep
	// only display metadata after the temporary adapters have been closed.
	for i := range data.Index.Groups {
		spec := &data.Index.Groups[i]
		nodes := delayTargets(cfg, spec.Name)
		// Keep the subscription's original order for an unfiltered include-all.
		if spec.IncludeAll && len(nodes) == len(data.Index.Names)+len(spec.Members) &&
			!slices.ContainsFunc(nodes, func(p C.Proxy) bool { return p.ProxyInfo().ProviderName != "" }) {
			continue
		}
		spec.IncludeAll = false
		spec.Members = make([]string, 0, len(nodes))
		for _, node := range nodes {
			spec.Members = append(spec.Members, node.Name())
			if node.ProxyInfo().ProviderName != "" {
				data.Index.Protocols[node.Name()] = strings.ToUpper(node.Type().String())
			}
		}
	}
	return cfg, cachedProfileGroups{sp.ID, sp.UpdatedAtMs, data.GroupNames, data.Index}, nil
}

func hasChainedProxies(cfg *config.Config) bool {
	for _, provider := range cfg.Providers {
		for _, proxy := range provider.Proxies() {
			if proxy.ProxyInfo().DialerProxy != "" {
				return true
			}
		}
	}
	return false
}

func (m *Manager) runGroupDelayTest(ctx context.Context, targets []C.Proxy, testURL string) {
	// Give every node a first attempt before spending more time on slow ones.
	// Only retry timeouts, through the same proxy and against the same endpoint.
	retry := m.runDelayPass(ctx, targets, testURL, delayConcurrency, delayTimeout, false)
	if len(retry) != 0 && ctx.Err() == nil {
		m.runDelayPass(ctx, retry, testURL, retryConcurrency, retryTimeout, true)
	}
}

func (m *Manager) runDelayPass(ctx context.Context, targets []C.Proxy, testURL string, parallel int, timeout time.Duration, retrying bool) []C.Proxy {
	expected, _ := utils.NewUnsignedRanges[uint16]("200-204")
	sem := make(chan struct{}, parallel)
	var wg sync.WaitGroup
	var retry []C.Proxy

schedule:
	for i, node := range targets {
		// Avoid a burst of simultaneous handshakes on the physical link.
		// Queueing and the initial ramp-up don't consume a node's timeout.
		if i > 0 && i < parallel {
			select {
			case <-ctx.Done():
				break schedule
			case <-time.After(probeStagger):
			}
		}
		select {
		case <-ctx.Done():
			break schedule
		case sem <- struct{}{}:
		}
		wg.Go(func() {
			defer func() { <-sem }()
			if retrying {
				m.mu.Lock()
				if ctx.Err() == nil {
					m.pendingDelays[node.Name()] = delayRetrying
				}
				m.mu.Unlock()
			}
			if ctx.Err() != nil {
				return
			}
			tCtx, cancel := context.WithTimeout(ctx, timeout)
			defer cancel()

			d, err := node.URLTest(tCtx, testURL, expected)
			if ctx.Err() != nil {
				return
			}
			ms := delayFailed
			var networkErr net.Error
			switch {
			case tCtx.Err() == context.DeadlineExceeded || errors.Is(err, context.DeadlineExceeded) ||
				(errors.As(err, &networkErr) && networkErr.Timeout()):
				ms = delayTimedOut
			case err == nil && d > 0 && node.AliveForTestUrl(testURL):
				ms = int(d)
			}
			m.mu.Lock()
			if ctx.Err() == nil {
				if ms == delayTimedOut && !retrying {
					retry = append(retry, node)
				} else {
					delete(m.pendingDelays, node.Name())
					m.delays[node.Name()] = ms
				}
			}
			m.mu.Unlock()
		})
	}
	wg.Wait()
	return retry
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
	m.pendingDelays = nil
}
