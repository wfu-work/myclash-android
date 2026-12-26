package engine

import (
	"encoding/json"
	"fmt"
	"net"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

// Terminate both the CONNECT and the tunneled HEAD on loopback. The target
// cannot resolve directly, so a successful result requires the chosen proxy.
func delayFixture(t *testing.T) (*Manager, <-chan struct{}, chan<- struct{}) {
	t.Helper()
	requests := make(chan struct{}, 10)
	release := make(chan struct{})
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case r.Method == http.MethodConnect && r.Host == "probe.invalid:80":
			w.WriteHeader(http.StatusOK)
		case r.Method == http.MethodHead && r.URL.Path == "/generate_204":
			requests <- struct{}{}
			select {
			case <-release:
				w.WriteHeader(http.StatusNoContent)
			case <-r.Context().Done():
			}
		default:
			t.Errorf("unexpected request %s %s", r.Method, r.URL)
			w.WriteHeader(http.StatusBadRequest)
		}
	}))
	t.Cleanup(server.Close)
	m := NewManager()
	t.Cleanup(func() { _ = m.Stop() })
	if err := m.Init(t.TempDir(), make([]byte, 32)); err != nil {
		t.Fatal(err)
	}
	if m.TestGroupDelayAsync("Main") == nil {
		t.Fatal("accepted a test without a subscription")
	}
	yaml := fmt.Sprintf(`
proxies:
  - {name: Local, type: http, server: 127.0.0.1, port: %d, dialer-proxy: DIRECT}
proxy-groups:
  - {name: Main, type: select, proxies: [Nested, REJECT]}
  - {name: Nested, type: select, proxies: [REJECT, Local]}
`, server.Listener.Addr().(*net.TCPAddr).Port)
	if err := m.ImportLocalProfile("First", []byte(yaml)); err != nil {
		t.Fatal(err)
	}
	if err := m.SelectProxy("Nested", "Local"); err != nil {
		t.Fatal(err)
	}
	return m, requests, release
}

func disconnectedGroup(t *testing.T, m *Manager) GroupWire {
	t.Helper()
	data, err := m.SnapshotJSON()
	if err != nil {
		t.Fatal(err)
	}
	var snapshot CoreSnapshot
	if err := json.Unmarshal(data, &snapshot); err != nil {
		t.Fatal(err)
	}
	if snapshot.Running || snapshot.TunActive || len(snapshot.Connections) != 0 || m.applied != nil {
		t.Fatal("probe started a proxy session")
	}
	return snapshot.ProxyGroups[0]
}

func startProbe(t *testing.T, m *Manager, requests <-chan struct{}) {
	t.Helper()
	if err := m.testGroupDelayAsync("Main", "http://probe.invalid/generate_204"); err != nil {
		t.Fatal(err)
	}
	select {
	case <-requests:
	case <-time.After(3 * time.Second):
		t.Fatal("selected HTTP proxy did not receive the probe")
	}
	if g := disconnectedGroup(t, m); !g.IsTesting || g.Nodes[0].DelayMs != delayPending {
		t.Fatal("missing progress in disconnected snapshot")
	}
}

func TestDisconnectedDelayUsesSavedSelectionAndPublishesResults(t *testing.T) {
	m, requests, release := delayFixture(t)
	startProbe(t, m, requests)
	close(release)
	m.delayJobs.Wait()
	group := disconnectedGroup(t, m)
	if group.IsTesting || group.Nodes[0].DelayMs <= 0 || group.Nodes[1].DelayMs != delayFailed {
		t.Fatalf("unexpected results for Nested and REJECT: %+v", group)
	}
}

func awaitProxyRetry(t *testing.T, m *Manager, requests <-chan struct{}) {
	t.Helper()
	select {
	case <-requests:
	case <-time.After(delayTimeout + 3*time.Second):
		t.Fatal("the timed out request did not retry through the selected proxy")
	}
	data, err := m.SnapshotJSON()
	if err != nil {
		t.Fatal(err)
	}
	var snapshot CoreSnapshot
	if err := json.Unmarshal(data, &snapshot); err != nil {
		t.Fatal(err)
	}
	g := snapshot.ProxyGroups[0]
	if !g.IsTesting || g.Nodes[0].DelayMs != delayRetrying || g.Nodes[1].DelayMs != delayFailed {
		t.Fatalf("only the timeout should be retried: %+v", g)
	}
}

func TestLiveDelayRecoversOnRetryThroughSameProxy(t *testing.T) {
	m, requests, release := delayFixture(t)
	if err := m.Start(StartOptions{Mode: "rule", MixedPort: FreeMixedAddr(t).Port}); err != nil {
		t.Fatal(err)
	}
	if err := m.testGroupDelayAsync("Main", "http://probe.invalid/generate_204"); err != nil {
		t.Fatal(err)
	}
	select {
	case <-requests:
	case <-time.After(3 * time.Second):
		t.Fatal("running core did not send the first probe")
	}
	awaitProxyRetry(t, m, requests)
	close(release)
	m.delayJobs.Wait()
	if d := m.delays["Nested"]; !m.running || d <= 0 || d >= int(delayTimeout.Milliseconds()) || len(requests) != 0 {
		t.Fatalf("expected latency of the successful retry only, got %d", d)
	}
}

func TestDisconnectedProbeDeadlineAndRetestCancellation(t *testing.T) {
	m, requests, _ := delayFixture(t)
	startProbe(t, m, requests)
	awaitProxyRetry(t, m, requests)
	m.delayJobs.Wait()
	if g := disconnectedGroup(t, m); g.IsTesting || g.Nodes[0].DelayMs != delayTimedOut || len(requests) != 0 {
		t.Fatalf("did not distinguish a deadline from a refusal: %+v", g)
	}
	startProbe(t, m, requests)
	awaitProxyRetry(t, m, requests)
	m.SetSuspended(true)
	m.delayJobs.Wait()
	if g := disconnectedGroup(t, m); g.IsTesting || g.Nodes[0].DelayMs != delayTimedOut {
		t.Fatalf("screen off lost the previous result: %+v", g)
	}
}

func TestDisconnectedDelayCancellationAndProfileSwitch(t *testing.T) {
	m, requests, release := delayFixture(t)
	if err := m.ImportLocalProfile("Second", []byte(`
proxies: [{name: Nested, type: http, server: 127.0.0.1, port: 1}]
proxy-groups: [{name: Main, type: select, proxies: [Nested]}]
`)); err != nil {
		t.Fatal(err)
	}
	startProbe(t, m, requests)
	m.CancelDelayTest()
	m.delayJobs.Wait()
	if g := disconnectedGroup(t, m); g.IsTesting || g.Nodes[0].DelayMs != -1 {
		t.Fatalf("canceled probe reported a result: %+v", g)
	}
	startProbe(t, m, requests)
	if err := m.SelectActiveProfile(m.state.Profiles[1].ID); err != nil {
		t.Fatal(err)
	}
	close(release)
	m.delayJobs.Wait()
	if g := disconnectedGroup(t, m); g.IsTesting || len(g.Nodes) != 1 || g.Nodes[0].DelayMs != -1 {
		t.Fatalf("old results leaked across profiles: %+v", g)
	}
}

func TestStartDrainsStandaloneProbeBeforeSwitchingToLiveAdapters(t *testing.T) {
	m, requests, release := delayFixture(t)
	port := FreeMixedAddr(t).Port
	startProbe(t, m, requests)
	if err := m.Start(StartOptions{Mode: "rule", MixedPort: port}); err != nil {
		t.Fatal(err)
	}
	if !m.running || m.testingGroup != "" || m.delayCancel != nil {
		t.Fatal("start did not retire the disconnected test")
	}
	close(release)
	if err := m.testGroupDelayAsync("Main", "http://probe.invalid/generate_204"); err != nil {
		t.Fatal(err)
	}
	m.delayJobs.Wait()
	if !m.running || m.delays["Nested"] <= 0 {
		t.Fatal("the live group lost its saved selection or stopped during testing")
	}
	if err := m.Stop(); err != nil {
		t.Fatal(err)
	}
	if err := m.testGroupDelayAsync("Main", "http://probe.invalid/generate_204"); err != nil {
		t.Fatal(err)
	}
	m.delayJobs.Wait()
	if g := disconnectedGroup(t, m); g.IsTesting || g.Nodes[0].DelayMs <= 0 || len(requests) != 2 {
		t.Fatalf("probe failed after stop: %+v", g)
	}
}

func TestDisconnectedDelayPublishesInlineProviderNodes(t *testing.T) {
	m := NewManager()
	t.Cleanup(func() { _ = m.Stop() })
	if err := m.Init(t.TempDir(), make([]byte, 32)); err != nil {
		t.Fatal(err)
	}
	raw := []byte(`
proxy-providers:
  Local:
    type: inline
    payload:
      - {name: NodeA, type: http, server: 127.0.0.1, port: 1}
      - {name: NodeB, type: http, server: 127.0.0.1, port: 1}
proxy-groups:
  - {name: Auto, type: url-test, use: [Local], filter: NodeB}
`)
	if err := m.ImportLocalProfile("Inline", raw); err != nil {
		t.Fatal(err)
	}
	if err := m.TestGroupDelayAsync("Auto"); err != nil {
		t.Fatal(err)
	}
	m.delayJobs.Wait()
	group := disconnectedGroup(t, m)
	if len(group.Nodes) != 1 || group.Nodes[0].Name != "NodeB" || group.Nodes[0].DelayMs != 0 {
		t.Fatalf("missing or unfiltered provider results: %+v", group)
	}
}
