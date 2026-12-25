package engine_test

import (
	"crypto/rand"
	"encoding/json"
	"net"
	"os"
	"syscall"
	"testing"

	"github.com/metacubex/mihomo/tunnel"
	"myclashcore/engine"
)

func TestPackTrafficMatchesBitLayout(t *testing.T) {
	if got := engine.PackTraffic(0, 0); got != 0 {
		t.Fatalf("expected 0 for zero traffic, got %d", got)
	}
	// 512 upload (high 32), 980 download (low 32)
	packed := engine.PackTraffic(512, 980)
	hi := uint32(uint64(packed) >> 32)
	lo := uint32(uint64(packed) & 0xFFFFFFFF)
	if hi != 512 || lo != 980 {
		t.Fatalf("unexpected words hi=%d lo=%d", hi, lo)
	}
}

func TestManagerLocalImportSelectionAndSnapshot(t *testing.T) {
	dir := t.TempDir()
	key := make([]byte, 32)
	if _, err := rand.Read(key); err != nil {
		t.Fatal(err)
	}

	mgr := engine.NewManager()
	if err := mgr.Init(dir, key); err != nil {
		t.Fatalf("init failed: %v", err)
	}

	sampleYAML := `
proxies:
  - name: "香港 01 · IEPL"
    type: ss
    server: hk.example.com
    port: 443
    cipher: aes-128-gcm
    password: "secret"
  - name: "东京 02 · BGP"
    type: ss
    server: jp.example.com
    port: 443
    cipher: aes-128-gcm
    password: "secret"
proxy-groups:
  - name: "节点选择"
    type: select
    proxies:
      - "香港 01 · IEPL"
      - "东京 02 · BGP"
rules:
  - MATCH,节点选择
`
	if err := mgr.ImportLocalProfile("测试配置", []byte(sampleYAML)); err != nil {
		t.Fatalf("import local profile failed: %v", err)
	}
	if err := mgr.SelectProxy("节点选择", "东京 02 · BGP"); err != nil {
		t.Fatalf("select proxy failed: %v", err)
	}
	if err := mgr.ToggleFavorite("东京 02 · BGP"); err != nil {
		t.Fatalf("toggle favorite failed: %v", err)
	}

	rawSnap, err := mgr.SnapshotJSON()
	if err != nil {
		t.Fatalf("snapshot json failed: %v", err)
	}
	var snap engine.CoreSnapshot
	if err := json.Unmarshal(rawSnap, &snap); err != nil {
		t.Fatalf("unmarshal snapshot: %v", err)
	}
	if len(snap.Profiles) != 1 || len(snap.ProxyGroups) != 1 {
		t.Fatalf("unexpected snapshot counts: %+v", snap)
	}
	if snap.ProxyGroups[0].SelectedNode != "东京 02 · BGP" {
		t.Fatalf("expected selected node 东京 02 · BGP, got %s", snap.ProxyGroups[0].SelectedNode)
	}
	if snap.ProxyGroups[0].Nodes[1].RegionCode != "JP" || !snap.ProxyGroups[0].Nodes[1].IsFavorite {
		t.Fatalf("expected JP region and favorite on node 2: %+v", snap.ProxyGroups[0].Nodes[1])
	}
}

func TestManagerScreenOffSuspendPreservesTunnelRunningAndStartClosesDetachedFdOnFailure(t *testing.T) {
	dir := t.TempDir()
	key := make([]byte, 32)
	_, _ = rand.Read(key)

	mgr := engine.NewManager()
	if err := mgr.Init(dir, key); err != nil {
		t.Fatal(err)
	}

	// Start with no profile must close any detached TunFd passed in so Android VPN never blackholes
	rFile, wFile, err := os.Pipe()
	if err != nil {
		t.Fatal(err)
	}
	defer wFile.Close()
	dupFd, err := syscall.Dup(int(rFile.Fd()))
	rFile.Close()
	if err != nil {
		t.Fatal(err)
	}

	if err := mgr.Start(engine.StartOptions{TunEnabled: true, TunFd: dupFd, MixedPort: 17891, Mode: "rule"}); err == nil {
		t.Fatalf("expected Start without profile to fail")
	}
	// Verify dupFd was closed by Start on failure (Close again must return EBADF)
	if closeErr := syscall.Close(dupFd); closeErr == nil {
		t.Fatalf("expected detached TunFd %d to be closed on Start failure", dupFd)
	}

	// Import a valid profile and occupy a TCP port to verify port bind conflict fails Start
	sampleYAML := `
proxies:
  - name: "🇭🇰 香港 01"
    type: ss
    server: 127.0.0.1
    port: 443
    cipher: aes-128-gcm
    password: "secret"
proxy-groups:
  - name: "节点选择"
    type: select
    proxies:
      - "🇭🇰 香港 01"
rules:
  - MATCH,节点选择
`
	if err := mgr.ImportLocalProfile("EmojiSub", []byte(sampleYAML)); err != nil {
		t.Fatal(err)
	}

	occupied, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	occupiedPort := occupied.Addr().(*net.TCPAddr).Port
	if err := mgr.Start(engine.StartOptions{TunEnabled: false, MixedPort: occupiedPort, Mode: "rule"}); err == nil {
		occupied.Close()
		_ = mgr.Stop()
		t.Fatalf("expected Start on occupied mixedPort %d to return bind error", occupiedPort)
	}
	occupied.Close()

	// Start on free port and verify SetSuspended(true) does NOT set tunnel.Status() to tunnel.Suspend
	freeLn, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	freePort := freeLn.Addr().(*net.TCPAddr).Port
	freeLn.Close()

	if err := mgr.Start(engine.StartOptions{TunEnabled: false, MixedPort: freePort, Mode: "rule"}); err != nil {
		t.Fatalf("expected Start on free port %d to succeed, got: %v", freePort, err)
	}
	defer mgr.Stop()

	mgr.SetSuspended(true)
	if tunnel.Status() == tunnel.Suspend {
		t.Fatalf("SetSuspended(true) on screen-off must NOT put Mihomo tunnel into Suspend packet-drop mode")
	}
}
