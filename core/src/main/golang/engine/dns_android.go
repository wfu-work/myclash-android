//go:build android && cmfa

package engine

import "github.com/metacubex/mihomo/dns"

func applyPlatformSystemDNS(servers []string) {
	dns.UpdateSystemDNS(servers)
	dns.FlushCacheWithDefaultResolver()
}
