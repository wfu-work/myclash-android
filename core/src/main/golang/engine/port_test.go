package engine

import (
	"errors"
	"net"
	"syscall"
	"testing"
)

// A TCP port chosen by the OS may already be in use by an unrelated UDP socket.
func FreeMixedAddr(t *testing.T) *net.TCPAddr {
	t.Helper()
	for range 10 {
		tcp, err := net.Listen("tcp4", "127.0.0.1:0")
		if err != nil {
			t.Fatal(err)
		}
		addr := tcp.Addr().(*net.TCPAddr)
		udp, err := net.ListenPacket("udp4", addr.String())
		tcp.Close()
		if errors.Is(err, syscall.EADDRINUSE) {
			continue
		}
		if err != nil {
			t.Fatal(err)
		}
		udp.Close()
		return addr
	}
	t.Fatal("could not reserve a free TCP and UDP port")
	return nil
}
