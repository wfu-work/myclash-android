package dns

import (
	"sync"
	"testing"
)

func TestConcurrentAndroidDNS(t *testing.T) {
	defer UpdateSystemDNS(nil)
	client := newSystemClient()
	servers := []string{"192.0.2.53:53", "[2001:db8::53]:53"}
	UpdateSystemDNS(servers)
	if client.Address() != "system(udp://192.0.2.53:53,udp://[2001:db8::53]:53)" {
		t.Fatalf("bad endpoint list: %s", client.Address())
	}
	var workers sync.WaitGroup
	for i := 0; i < 4; i++ {
		workers.Add(1)
		go func() {
			defer workers.Done()
			for n := 0; n < 100; n++ {
				UpdateSystemDNS(servers)
				client.ResetConnection()
				snapshot, _ := client.getDnsClients()
				if len(snapshot) != 0 && len(snapshot) != 2 {
					t.Error("partial generation")
				}
				UpdateSystemDNS(nil)
			}
		}()
	}
	workers.Wait()
}
