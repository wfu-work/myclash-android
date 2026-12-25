package engine

import (
	"slices"
	"testing"
)

func TestSystemDNSEndpoints(t *testing.T) {
	got := systemDNSEndpoints([]string{" 192.0.2.53 ", "2001:db8::53", "fe80::1%wlan0", "::ffff:192.0.2.53", "", "::", "invalid", "224.0.0.1"})
	want := []string{"192.0.2.53:53", "[2001:db8::53]:53", "[fe80::1%wlan0]:53"}
	if !slices.Equal(got, want) || len(systemDNSEndpoints(nil)) != 0 {
		t.Fatalf("bad resolver order or formatting: %v", got)
	}
}
