//go:build !(android && cmfa)

package engine

import "github.com/metacubex/mihomo/component/resolver"

func applyPlatformSystemDNS(_ []string) {
	if resolver.SystemResolver != nil {
		resolver.ClearCache()
		resolver.ResetConnection()
	}
}
