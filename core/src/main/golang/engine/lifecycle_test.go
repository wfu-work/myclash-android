package engine_test

import (
	"encoding/json"
	"net"
	"os"
	"path/filepath"
	"testing"

	"myclashcore/engine"
)

func testManager(t *testing.T) (*engine.Manager, string) {
	t.Helper()
	dir := t.TempDir()
	m := engine.NewManager()
	if err := m.Init(dir, make([]byte, 32)); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = m.Stop() })
	return m, dir
}

func addFixture(t *testing.T, m *engine.Manager, name string) {
	t.Helper()
	yaml := "proxies:\n  - {name: Loopback, type: http, server: 127.0.0.1, port: 19888}\n" +
		"proxy-groups:\n  - {name: " + name + ", type: select, proxies: [DIRECT, Loopback]}\n" +
		"rules:\n  - MATCH," + name + "\n"
	if err := m.ImportLocalProfile(name, []byte(yaml)); err != nil {
		t.Fatal(err)
	}
}

func readSnapshot(t *testing.T, m *engine.Manager) engine.CoreSnapshot {
	t.Helper()
	raw, err := m.SnapshotJSON()
	if err != nil {
		t.Fatal(err)
	}
	var snap engine.CoreSnapshot
	if err := json.Unmarshal(raw, &snap); err != nil {
		t.Fatal(err)
	}
	return snap
}

func TestSnapshotListsAlwaysSerializeAsArrays(t *testing.T) {
	m, _ := testManager(t)
	assertArrays := func() {
		t.Helper()
		s := readSnapshot(t, m)
		if s.Profiles == nil || s.ProxyGroups == nil || s.Connections == nil || s.Logs == nil {
			t.Errorf("null list in snapshot: %+v", s)
		}
	}
	assertArrays()
	addFixture(t, m, "First")
	assertArrays()
	if err := m.Dispatch(engine.ActionRequest{Type: "clear_logs"}); err != nil {
		t.Fatal(err)
	}
	assertArrays()
}

func startLocal(t *testing.T, m *engine.Manager) string {
	t.Helper()
	addr := engine.FreeMixedAddr(t)
	if err := m.Start(engine.StartOptions{MixedPort: addr.Port, Mode: "rule"}); err != nil {
		t.Fatal(err)
	}
	return addr.String()
}

func assertReleased(t *testing.T, addr string) {
	t.Helper()
	if ln, err := net.Listen("tcp4", addr); err != nil {
		t.Errorf("TCP still bound: %v", err)
	} else {
		ln.Close()
	}
	if ln, err := net.ListenPacket("udp4", addr); err != nil {
		t.Errorf("UDP still bound: %v", err)
	} else {
		ln.Close()
	}
}

func TestStopReleasesMixedListeners(t *testing.T) {
	m, _ := testManager(t)
	addFixture(t, m, "Only")
	addr := startLocal(t, m)
	for range 2 {
		if err := m.Stop(); err != nil {
			t.Fatal(err)
		}
		assertReleased(t, addr)
	}
}

func TestDeleteActiveReplacesLiveGroupsAndStopsOnLastProfile(t *testing.T) {
	m, _ := testManager(t)
	addFixture(t, m, "First")
	addFixture(t, m, "Other")
	addr := startLocal(t, m)
	before := readSnapshot(t, m)
	if err := m.DeleteProfile(before.ActiveProfileID); err != nil {
		t.Fatal(err)
	}
	s := readSnapshot(t, m)
	if !s.Running || s.ActiveProfileID != before.Profiles[1].ID || len(s.ProxyGroups) != 1 || s.ProxyGroups[0].Name != "Other" {
		t.Errorf("active profile and live groups disagree: %+v", s)
	}
	if err := m.DeleteProfile(s.ActiveProfileID); err != nil {
		t.Fatal(err)
	}
	s = readSnapshot(t, m)
	if s.Running || len(s.Profiles) != 0 || s.ActiveProfileID != "" {
		t.Errorf("last deletion did not stop: %+v", s)
	}
	assertReleased(t, addr)
}

func TestFailedProfileCommitKeepsRunningSelection(t *testing.T) {
	m, dir := testManager(t)
	addFixture(t, m, "First")
	addFixture(t, m, "Other")
	startLocal(t, m)
	before := readSnapshot(t, m)
	// A directory at the target path makes atomic rename fail even when running as root.
	path := filepath.Join(dir, "profiles.bin")
	if err := os.Remove(path); err != nil {
		t.Fatal(err)
	}
	if err := os.Mkdir(path, 0700); err != nil {
		t.Fatal(err)
	}
	if m.ImportLocalProfile("Unsaved", []byte("proxies: [{name: Loopback, type: http, server: 127.0.0.1, port: 19888}]\nrules: [\"MATCH,DIRECT\"]")) == nil {
		t.Fatal("import should fail")
	}
	if m.SelectActiveProfile(before.Profiles[1].ID) == nil {
		t.Fatal("selection should fail")
	}
	if m.DeleteProfile(before.ActiveProfileID) == nil {
		t.Fatal("deletion should fail")
	}
	s := readSnapshot(t, m)
	if !s.Running || s.ActiveProfileID != before.ActiveProfileID || len(s.Profiles) != 2 || s.ProxyGroups[0].Name != "First" {
		t.Fatalf("failed commit replaced live profile: %+v", s)
	}
}

func TestOccupiedUDPPortRollsBackAndAllowsRetry(t *testing.T) {
	m, _ := testManager(t)
	addFixture(t, m, "Only")
	busy, err := net.ListenPacket("udp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer busy.Close()
	addr := busy.LocalAddr().(*net.UDPAddr)
	opts := engine.StartOptions{MixedPort: addr.Port, Mode: "rule"}
	if m.Start(opts) == nil || readSnapshot(t, m).Running {
		t.Fatal("mixed server must not report success when UDP is occupied")
	}
	busy.Close()
	assertReleased(t, addr.String())
	if err := m.Start(opts); err != nil {
		t.Fatal(err)
	}
}

func TestLockedVaultSnapshotRetainsDiagnostic(t *testing.T) {
	dir := t.TempDir()
	if err := os.WriteFile(filepath.Join(dir, "profiles.bin"), []byte("broken"), 0600); err != nil {
		t.Fatal(err)
	}
	m := engine.NewManager()
	if m.Init(dir, make([]byte, 32)) == nil {
		t.Fatal("invalid vault should be rejected")
	}
	s := readSnapshot(t, m)
	if !s.VaultLocked || s.ErrorBanner == "" || s.Profiles == nil || s.ProxyGroups == nil || s.Connections == nil {
		t.Fatalf("locked snapshot lost its diagnostic or array fields: %+v", s)
	}
}

func TestUnmeasuredNodesAndStoppingPendingProbes(t *testing.T) {
	m, _ := testManager(t)
	if err := m.ImportLocalProfile("First", []byte("proxies: [{name: Loopback, type: http, server: 127.0.0.1, port: 19888}]")); err != nil {
		t.Fatal(err)
	}
	addr := startLocal(t, m)
	group := readSnapshot(t, m).ProxyGroups[0]
	for _, n := range group.Nodes {
		if n.DelayMs != -1 {
			t.Fatalf("unmeasured delay for %s = %d", n.Name, n.DelayMs)
		}
	}
	// Supersede real probes, without sending any external traffic.
	for range 40 {
		if err := m.TestGroupDelayAsync(group.Name); err != nil {
			t.Fatal(err)
		}
	}
	if err := m.Stop(); err != nil {
		t.Fatal(err)
	}
	if m.TestGroupDelayAsync("missing") == nil {
		t.Fatal("accepted a nonexistent group")
	}
	assertReleased(t, addr)
}
