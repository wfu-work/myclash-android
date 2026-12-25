//go:build android && cmfa

// Android integration for the pinned Mihomo dns package. Resolver readers,
// including asynchronous resets, must see an entire immutable generation.
package dns

import (
	"sync/atomic"

	"github.com/metacubex/mihomo/component/resolver"
)

var platformResolvers atomic.Pointer[[]dnsClient]

func UpdateSystemDNS(endpoints []string) {
	nameservers := make([]NameServer, len(endpoints))
	for i, endpoint := range endpoints {
		nameservers[i].Addr = endpoint
	}
	next := transform(nameservers, nil)
	platformResolvers.Store(&next)
}

func (*systemClient) getDnsClients() ([]dnsClient, error) {
	clients := platformResolvers.Load()
	if clients == nil {
		return nil, nil
	}
	return *clients, nil
}

func (c *systemClient) ResetConnection() {
	clients, _ := c.getDnsClients()
	for _, client := range clients {
		client.ResetConnection()
	}
}

func FlushCacheWithDefaultResolver() {
	resolver.ClearCache()
	resolver.ResetConnection()
}
