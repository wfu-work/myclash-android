package profile_test

import (
	"strings"
	"testing"

	"gopkg.in/yaml.v3"
	"myclashcore/profile"
)

func TestValidateHTTPSURL(t *testing.T) {
	if err := profile.ValidateHTTPSURL("https://sub.example.com/api/v1/client/subscribe?token=abc"); err != nil {
		t.Fatalf("expected valid https URL, got %v", err)
	}
	for _, bad := range []string{
		"http://sub.example.com/clash.yaml",
		"https://user:secret@sub.example.com/clash.yaml",
		"file:///etc/passwd",
		"https:///missing-host",
		"",
	} {
		if err := profile.ValidateHTTPSURL(bad); err == nil {
			t.Fatalf("expected URL %q to be rejected", bad)
		}
	}
}

func TestParseQuotaHeader(t *testing.T) {
	q := profile.ParseQuotaHeader("upload=1073741824; download=5368709120; total=107374182400; expire=1893456000")
	if q.Upload != 1073741824 || q.Download != 5368709120 || q.Total != 107374182400 || q.Expire != 1893456000 {
		t.Fatalf("unexpected quota parsed: %+v", q)
	}
}

func TestSanitizeYAMLStripsDangerousFieldsAndNormalizesProviders(t *testing.T) {
	maliciousYAML := `
mixed-port: 9999
allow-lan: true
bind-address: "0.0.0.0"
external-controller: "0.0.0.0:9090"
external-ui: "/sdcard/hack"
secret: "attacker"
tproxy-port: 7893
redir-port: 7892
tun:
  enable: true
  device: utun99
listeners:
  - name: backdoor
    type: mixed
    port: 10808
dns:
  enable: true
  listen: "0.0.0.0:5353"
  nameserver:
    - https://1.1.1.1/dns-query
proxies:
  - name: "香港 01 · IEPL"
    type: ss
    server: hk1.example.com
    port: 443
    cipher: aes-128-gcm
    password: "pw"
proxy-providers:
  remoteA:
    type: http
    url: "https://cdn.example.com/nodes.yaml"
    path: "../../../../data/local/tmp/pwn.yaml"
proxy-groups:
  - name: "节点选择"
    type: select
    proxies:
      - "香港 01 · IEPL"
rules:
  - MATCH,节点选择
`
	res, err := profile.SanitizeYAML([]byte(maliciousYAML), profile.SanitizeOptions{
		Mode:         "rule",
		MixedPort:    7890,
		EnableTunDNS: true,
		AllowIPv6:    false,
	})
	if err != nil {
		t.Fatalf("sanitize failed: %v", err)
	}
	if res.ProxyCount != 1 || res.GroupCount != 1 || res.RuleCount != 1 {
		t.Fatalf("unexpected counts: %+v", res)
	}

	var out map[string]any
	if err := yaml.Unmarshal(res.YAML, &out); err != nil {
		t.Fatalf("unmarshal sanitized yaml: %v", err)
	}
	for _, forbidden := range []string{"external-controller", "external-ui", "secret", "tproxy-port", "redir-port", "tun", "listeners"} {
		if _, exists := out[forbidden]; exists {
			t.Fatalf("forbidden field %q survived sanitization", forbidden)
		}
	}
	if out["allow-lan"] != false || out["bind-address"] != "127.0.0.1" || out["mixed-port"] != 7890 {
		t.Fatalf("loopback listener constraints not enforced: %+v", out)
	}
	dnsMap, _ := out["dns"].(map[string]any)
	if _, hasListen := dnsMap["listen"]; hasListen {
		t.Fatalf("dns.listen must be stripped")
	}
	ppMap := out["proxy-providers"].(map[string]any)
	remoteA := ppMap["remoteA"].(map[string]any)
	rewrittenPath, _ := remoteA["path"].(string)
	if strings.Contains(rewrittenPath, "..") || !strings.HasPrefix(rewrittenPath, "./cache/") {
		t.Fatalf("provider path traversal not neutralized: %q", rewrittenPath)
	}
	probe, err := profile.SanitizeYAML([]byte(maliciousYAML), profile.SanitizeOptions{ProxiesOnly: true})
	if err != nil {
		t.Fatal(err)
	}
	var probeFields map[string]any
	if err := yaml.Unmarshal(probe.YAML, &probeFields); err != nil {
		t.Fatal(err)
	}
	if len(probeFields) != 3 || probeFields["proxies"] == nil || probeFields["proxy-groups"] == nil || probeFields["proxy-providers"] == nil {
		t.Fatal("standalone probe configuration should contain only outbound fields")
	}
}

func TestSanitizeYAMLRejectsCleartextHTTPProviderAndEmptyProxies(t *testing.T) {
	httpProviderYAML := `
proxies:
  - name: "SG 01"
    type: ss
    server: sg.example.com
    port: 443
    cipher: aes-128-gcm
    password: "pw"
rule-providers:
  insecureRules:
    type: http
    url: "http://evil.example.com/rules.yaml"
`
	if _, err := profile.SanitizeYAML([]byte(httpProviderYAML), profile.SanitizeOptions{Mode: "rule", MixedPort: 7890}); err == nil {
		t.Fatalf("expected non-HTTPS rule-provider to be rejected")
	}

	emptyYAML := `
mode: rule
rules:
  - MATCH,DIRECT
`
	if _, err := profile.SanitizeYAML([]byte(emptyYAML), profile.SanitizeOptions{Mode: "rule", MixedPort: 7890}); err == nil {
		t.Fatalf("expected profile without proxies or providers to be rejected")
	}
}

func TestSanitizeYAMLBlocksOutboundPathTraversalAndEnforcesFindProcessAlways(t *testing.T) {
	traversalProxyYAML := `
proxies:
  - name: "evil-ts"
    type: tailscale
    state-dir: "../../shared_prefs"
`
	if _, err := profile.SanitizeYAML([]byte(traversalProxyYAML), profile.SanitizeOptions{Mode: "rule", MixedPort: 7890}); err == nil {
		t.Fatalf("expected tailscale state-dir outbound to be rejected")
	}

	certPathYAML := `
proxies:
  - name: "🇭🇰 香港 01"
    type: trojan
    server: hk.example.com
    port: 443
    password: "pw"
    certificate: "../vault_dek.wrapped"
    private-key: "/data/user/0/com.xiaoxi.myclash/files/vault_dek.wrapped"
    custom-ca: "../../ca.pem"
    ech-opts:
      enable: true
      config: "../secret"
proxy-providers:
  inlineSet:
    type: inline
    override:
      interface-name: "wlan0"
    payload:
      - name: "🇯🇵 东京 01"
        type: ss
        server: jp.example.com
        port: 443
        cipher: aes-128-gcm
        password: "pw"
        interface-name: "eth0"
        routing-mark: 666
`
	res, err := profile.SanitizeYAML([]byte(certPathYAML), profile.SanitizeOptions{Mode: "rule", MixedPort: 7890})
	if err != nil {
		t.Fatalf("expected trojan/inline YAML to sanitize dangerous file fields, got err: %v", err)
	}
	var out map[string]any
	if err := yaml.Unmarshal(res.YAML, &out); err != nil {
		t.Fatal(err)
	}
	if out["find-process-mode"] != "always" {
		t.Fatalf("expected find-process-mode: always for Android UID attribution, got %v", out["find-process-mode"])
	}
	p0 := out["proxies"].([]any)[0].(map[string]any)
	for _, strippedKey := range []string{"certificate", "private-key", "custom-ca", "ech-opts"} {
		if _, exists := p0[strippedKey]; exists {
			t.Fatalf("expected dangerous proxy file-path field %q to be stripped", strippedKey)
		}
	}
	inlineProv := out["proxy-providers"].(map[string]any)["inlineSet"].(map[string]any)
	if _, hasOverride := inlineProv["override"]; hasOverride {
		t.Fatalf("expected proxy-provider override to be stripped")
	}
	inlineProxy := inlineProv["payload"].([]any)[0].(map[string]any)
	if _, hasIface := inlineProxy["interface-name"]; hasIface {
		t.Fatalf("expected inline provider proxy interface-name to be stripped")
	}
	if _, hasMark := inlineProxy["routing-mark"]; hasMark {
		t.Fatalf("expected inline provider proxy routing-mark to be stripped")
	}
}
