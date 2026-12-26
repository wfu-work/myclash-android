package profile

import (
	"context"
	"crypto/sha256"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"gopkg.in/yaml.v3"
)

const MaxProfileBytes = 8 << 20

type QuotaInfo struct {
	Upload   int64 `json:"upload"`
	Download int64 `json:"download"`
	Total    int64 `json:"total"`
	Expire   int64 `json:"expire"`
}

type SanitizeOptions struct {
	Mode         string
	MixedPort    int
	EnableTunDNS bool
	AllowIPv6    bool
	ProxiesOnly  bool
}

type SanitizedResult struct {
	YAML       []byte
	ProxyCount int
	GroupCount int
	RuleCount  int
	GroupNames []string
	Index      *GroupIndex
}

// GroupIndex is the only parsed data retained for disconnected previews.
// It deliberately excludes server addresses, credentials, rules and raw YAML.
type GroupIndex struct {
	Protocols map[string]string
	Names     []string
	Groups    []GroupSpec
}

type GroupSpec struct {
	Name, Type string
	Members    []string
	IncludeAll bool
}

func previewIndex(proxies, groups []any) *GroupIndex {
	idx := &GroupIndex{Protocols: make(map[string]string, len(proxies))}
	for _, value := range proxies {
		p, _ := value.(map[string]any)
		name, _ := p["name"].(string)
		typ, _ := p["type"].(string)
		if name != "" {
			idx.Names = append(idx.Names, name)
			idx.Protocols[name] = strings.ToUpper(typ)
		}
	}
	for _, value := range groups {
		g, _ := value.(map[string]any)
		var spec GroupSpec
		spec.Name, _ = g["name"].(string)
		if spec.Name == "" {
			continue
		}
		spec.Type, _ = g["type"].(string)
		spec.IncludeAll, _ = g["include-all"].(bool)
		members, _ := g["proxies"].([]any)
		for _, m := range members {
			if name, ok := m.(string); ok && name != "" {
				spec.Members = append(spec.Members, name)
			}
		}
		idx.Groups = append(idx.Groups, spec)
	}
	return idx
}

type GeoInfo struct {
	RegionCode string
	CityLabel  string
	Latitude   float32
	Longitude  float32
}

func ValidateHTTPSURL(rawURL string) error {
	s := strings.TrimSpace(rawURL)
	if s == "" {
		return errors.New("请输入完整的 HTTPS 订阅地址")
	}
	u, err := url.Parse(s)
	if err != nil || u.Scheme != "https" || u.Hostname() == "" {
		return errors.New("仅允许安全的 HTTPS 订阅地址")
	}
	if u.User != nil {
		return errors.New("订阅地址不得内嵌明文用户名或密码")
	}
	return nil
}

func ParseQuotaHeader(header string) QuotaInfo {
	var q QuotaInfo
	for _, part := range strings.Split(header, ";") {
		key, val, ok := strings.Cut(strings.TrimSpace(part), "=")
		if !ok {
			continue
		}
		n, err := strconv.ParseInt(strings.TrimSpace(val), 10, 64)
		if err != nil || n < 0 || n > (1<<61) {
			continue
		}
		switch strings.ToLower(strings.TrimSpace(key)) {
		case "upload":
			q.Upload = n
		case "download":
			q.Download = n
		case "total":
			q.Total = n
		case "expire":
			q.Expire = n
		}
	}
	return q
}

func FetchRemoteYAML(ctx context.Context, rawURL string, transport http.RoundTripper) ([]byte, QuotaInfo, string, error) {
	if err := ValidateHTTPSURL(rawURL); err != nil {
		return nil, QuotaInfo{}, "", err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, strings.TrimSpace(rawURL), nil)
	if err != nil {
		return nil, QuotaInfo{}, "", errors.New("订阅地址格式错误")
	}
	req.Header.Set("User-Agent", "clash.meta/myclash-android")
	client := &http.Client{
		Timeout:   20 * time.Second,
		Transport: transport,
		CheckRedirect: func(r *http.Request, via []*http.Request) error {
			if len(via) > 4 {
				return errors.New("订阅重定向次数过多")
			}
			if err := ValidateHTTPSURL(r.URL.String()); err != nil {
				return err
			}
			r.Header.Del("Referer")
			return nil
		},
	}
	resp, err := client.Do(req)
	if err != nil {
		return nil, QuotaInfo{}, "", errors.New("订阅下载失败，请检查网络连接、证书或地址")
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		return nil, QuotaInfo{}, "", fmt.Errorf("订阅服务器返回 HTTP %d", resp.StatusCode)
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, MaxProfileBytes+1))
	if err != nil || len(body) == 0 || len(body) > MaxProfileBytes {
		return nil, QuotaInfo{}, "", errors.New("订阅内容为空或超过 8 MiB 限制")
	}
	q := ParseQuotaHeader(resp.Header.Get("Subscription-Userinfo"))
	return body, q, req.URL.Hostname(), nil
}

// SanitizeYAML rebuilds a Clash/Mihomo configuration strictly from the 10-field positive whitelist.
func SanitizeYAML(rawYAML []byte, opts SanitizeOptions) (SanitizedResult, error) {
	var raw map[string]any
	if err := yaml.Unmarshal(rawYAML, &raw); err != nil || raw == nil {
		return SanitizedResult{}, errors.New("无法解析配置，请确认格式为 Clash / Mihomo YAML")
	}

	mode := strings.ToLower(strings.TrimSpace(opts.Mode))
	switch mode {
	case "global", "direct", "rule":
	default:
		mode = "rule"
	}
	port := opts.MixedPort
	if port < 1024 || port > 65535 {
		port = 7890
	}

	out := map[string]any{
		"mode":              mode,
		"log-level":         "info",
		"allow-lan":         false,
		"bind-address":      "127.0.0.1",
		"mixed-port":        port,
		"ipv6":              opts.AllowIPv6,
		"find-process-mode": "always",
		"profile": map[string]any{
			"store-selected": false,
			"store-fake-ip":  false,
		},
	}

	whitelist := []string{
		"proxies", "proxy-groups", "rules", "sub-rules",
		"proxy-providers", "rule-providers", "hosts", "ipv6", "dns", "sniffer",
	}
	for _, k := range whitelist {
		if v, ok := raw[k]; ok {
			out[k] = v
		}
	}
	// Always honor user's explicit IPv6 preference over remote subscription defaults
	out["ipv6"] = opts.AllowIPv6

	for _, mapKey := range []string{"dns", "proxy-providers", "rule-providers"} {
		if v, exists := out[mapKey]; exists && v != nil {
			if _, ok := v.(map[string]any); !ok {
				return SanitizedResult{}, fmt.Errorf("%s 字段格式错误", mapKey)
			}
		}
	}

	if dnsMap, ok := out["dns"].(map[string]any); ok {
		delete(dnsMap, "listen")
		if opts.EnableTunDNS {
			dnsMap["enable"] = true
			dnsMap["ipv6"] = opts.AllowIPv6
			if _, hasNS := dnsMap["nameserver"]; !hasNS {
				dnsMap["nameserver"] = []string{"https://223.5.5.5/dns-query", "https://1.1.1.1/dns-query"}
			}
		}
	} else if opts.EnableTunDNS {
		out["dns"] = map[string]any{
			"enable":        true,
			"ipv6":          opts.AllowIPv6,
			"enhanced-mode": "fake-ip",
			"fake-ip-range": "198.18.0.1/16",
			"nameserver":    []string{"https://223.5.5.5/dns-query", "https://1.1.1.1/dns-query"},
		}
	}

	proxies, _ := out["proxies"].([]any)
	proxyProviders, _ := out["proxy-providers"].(map[string]any)
	if len(proxies)+len(proxyProviders) == 0 {
		return SanitizedResult{}, errors.New("未找到可用代理节点，请确认订阅为标准 Clash / Mihomo YAML")
	}

	for _, v := range proxies {
		p, ok := v.(map[string]any)
		if !ok {
			return SanitizedResult{}, errors.New("代理节点定义格式错误")
		}
		if err := sanitizeProxyObject(p); err != nil {
			return SanitizedResult{}, err
		}
	}

	for _, providerKind := range []string{"proxy-providers", "rule-providers"} {
		entries, _ := out[providerKind].(map[string]any)
		for name, entry := range entries {
			entryMap, ok := entry.(map[string]any)
			if !ok {
				return SanitizedResult{}, errors.New("代理或规则集合格式错误")
			}
			delete(entryMap, "path")
			delete(entryMap, "override")
			typ, _ := entryMap["type"].(string)
			switch strings.ToLower(strings.TrimSpace(typ)) {
			case "inline":
				if providerKind == "proxy-providers" {
					payloadList, _ := entryMap["payload"].([]any)
					for _, item := range payloadList {
						pm, ok := item.(map[string]any)
						if !ok {
							return SanitizedResult{}, errors.New("inline 代理集合节点格式错误")
						}
						if err := sanitizeProxyObject(pm); err != nil {
							return SanitizedResult{}, err
						}
					}
				}
			case "http":
				u, _ := entryMap["url"].(string)
				if err := ValidateHTTPSURL(u); err != nil {
					return SanitizedResult{}, errors.New("远程代理或规则集合必须使用安全 HTTPS 地址")
				}
				sum := sha256.Sum256([]byte(providerKind + ":" + name + ":" + u))
				entryMap["path"] = fmt.Sprintf("./cache/%x.yaml", sum[:16])
			default:
				return SanitizedResult{}, errors.New("仅支持 HTTPS 与 inline 类型的代理或规则集合")
			}
		}
	}

	groups, _ := out["proxy-groups"].([]any)
	var groupNames []string
	var fallbackGroup string
	if len(groups) == 0 {
		fallbackGroup = "节点选择"
		groupNames = []string{fallbackGroup}
		groups = []any{map[string]any{"name": fallbackGroup, "type": "select", "include-all": true}}
		out["proxy-groups"] = groups
	} else {
		for _, g := range groups {
			if gm, ok := g.(map[string]any); ok {
				if gn, _ := gm["name"].(string); strings.TrimSpace(gn) != "" {
					groupNames = append(groupNames, gn)
					if fallbackGroup == "" {
						fallbackGroup = gn
					}
				}
			}
		}
	}
	if fallbackGroup == "" {
		return SanitizedResult{}, errors.New("策略组缺少有效名称")
	}

	rules, _ := out["rules"].([]any)
	ruleCount := len(rules)
	if ruleCount == 0 {
		out["rules"] = []string{"MATCH," + fallbackGroup}
		ruleCount = 1
	}

	if opts.ProxiesOnly {
		// A disconnected test needs outbound adapters only. In particular, do
		// not load routing databases, DNS rules, listeners or rule providers.
		out = map[string]any{
			"proxies": proxies, "proxy-groups": groups, "proxy-providers": proxyProviders,
		}
	}
	encoded, err := yaml.Marshal(out)
	if err != nil {
		return SanitizedResult{}, errors.New("配置序列化失败")
	}

	return SanitizedResult{
		YAML:       encoded,
		ProxyCount: len(proxies),
		GroupCount: len(groupNames),
		RuleCount:  ruleCount,
		GroupNames: groupNames,
		Index:      previewIndex(proxies, groups),
	}, nil
}

func InferRegionGeo(nodeName string) GeoInfo {
	upper := strings.ToUpper(nodeName)
	switch {
	case strings.Contains(nodeName, "香港") || strings.Contains(upper, "HONG KONG") || hasToken(upper, "HK"):
		return GeoInfo{"HK", "Hong Kong", 22.32, 114.17}
	case strings.Contains(nodeName, "新加坡") || strings.Contains(nodeName, "狮城") || strings.Contains(upper, "SINGAPORE") || hasToken(upper, "SG"):
		return GeoInfo{"SG", "Singapore", 1.35, 103.82}
	case strings.Contains(nodeName, "大阪") || strings.Contains(upper, "OSAKA"):
		return GeoInfo{"JP", "Osaka", 34.69, 135.50}
	case strings.Contains(nodeName, "日本") || strings.Contains(nodeName, "东京") || strings.Contains(upper, "TOKYO") || strings.Contains(upper, "JAPAN") || hasToken(upper, "JP"):
		return GeoInfo{"JP", "Tokyo", 35.68, 139.69}
	case strings.Contains(nodeName, "台湾") || strings.Contains(nodeName, "台北") || strings.Contains(upper, "TAIWAN") || strings.Contains(upper, "TAIPEI") || hasToken(upper, "TW"):
		return GeoInfo{"TW", "Taipei", 25.03, 121.56}
	case strings.Contains(nodeName, "韩国") || strings.Contains(nodeName, "首尔") || strings.Contains(upper, "SEOUL") || strings.Contains(upper, "KOREA") || hasToken(upper, "KR"):
		return GeoInfo{"KR", "Seoul", 37.57, 126.98}
	case strings.Contains(nodeName, "西雅图") || strings.Contains(upper, "SEATTLE"):
		return GeoInfo{"US", "Seattle", 47.61, -122.33}
	case strings.Contains(nodeName, "圣何塞") || strings.Contains(nodeName, "硅谷") || strings.Contains(upper, "SAN JOSE"):
		return GeoInfo{"US", "San Jose", 37.34, -121.89}
	case strings.Contains(nodeName, "美国") || strings.Contains(nodeName, "洛杉矶") || strings.Contains(upper, "LOS ANGELES") || strings.Contains(upper, "USA") || hasToken(upper, "US"):
		return GeoInfo{"US", "Los Angeles", 34.05, -118.24}
	case strings.Contains(nodeName, "德国") || strings.Contains(nodeName, "法兰克福") || strings.Contains(upper, "FRANKFURT") || strings.Contains(upper, "GERMANY") || hasToken(upper, "DE"):
		return GeoInfo{"DE", "Frankfurt", 50.11, 8.68}
	case strings.Contains(nodeName, "英国") || strings.Contains(nodeName, "伦敦") || strings.Contains(upper, "LONDON") || hasToken(upper, "UK") || hasToken(upper, "GB"):
		return GeoInfo{"GB", "London", 51.51, -0.13}
	case strings.Contains(nodeName, "法国") || strings.Contains(nodeName, "巴黎") || strings.Contains(upper, "PARIS") || hasToken(upper, "FR"):
		return GeoInfo{"FR", "Paris", 48.86, 2.35}
	case strings.Contains(nodeName, "荷兰") || strings.Contains(nodeName, "阿姆斯特丹") || strings.Contains(upper, "AMSTERDAM") || hasToken(upper, "NL"):
		return GeoInfo{"NL", "Amsterdam", 52.37, 4.90}
	case strings.Contains(nodeName, "澳大利亚") || strings.Contains(nodeName, "悉尼") || strings.Contains(upper, "SYDNEY") || hasToken(upper, "AU"):
		return GeoInfo{"AU", "Sydney", -33.87, 151.21}
	default:
		return GeoInfo{"UN", "Relay", 22.32, 114.17}
	}
}

func hasToken(upper, code string) bool {
	if upper == code || strings.HasPrefix(upper, code+" ") || strings.HasPrefix(upper, code+"-") || strings.HasPrefix(upper, code+"_") {
		return true
	}
	for _, sep := range []string{" ", "-", "_", "[", "(", "·", "|"} {
		if strings.Contains(upper, sep+code+" ") || strings.Contains(upper, sep+code+"-") ||
			strings.Contains(upper, sep+code+"]") || strings.Contains(upper, sep+code+")") ||
			strings.HasSuffix(upper, sep+code) {
			return true
		}
	}
	return false
}

func sanitizeProxyObject(p map[string]any) error {
	typ, _ := p["type"].(string)
	switch strings.ToLower(strings.TrimSpace(typ)) {
	case "tailscale", "zerotier", "easytier", "ssh", "openvpn":
		return fmt.Errorf("出于本地文件安全边界考虑，不支持 %s 类型出站节点", typ)
	}
	for _, forbiddenKey := range []string{
		"interface-name",
		"routing-mark",
		"state-dir",
		"planet",
		"certificate",
		"private-key",
		"private-key-passphrase",
		"custom-ca",
		"ca",
		"ech-opts",
	} {
		delete(p, forbiddenKey)
	}
	return nil
}
