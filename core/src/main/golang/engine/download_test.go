package engine_test

import (
	"io"
	"net"
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/metacubex/mihomo/tunnel/statistic"
	"myclashcore/engine"
)

type roundTrip func(*http.Request) (*http.Response, error)

func (f roundTrip) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }

func TestSlowDownloadDoesNotBlockStopAndCanBeCancelled(t *testing.T) {
	m, _ := testManager(t)
	addFixture(t, m, "Initial")
	addr := startLocal(t, m)
	started := make(chan struct{})
	m.SetHTTPTransportForTest(roundTrip(func(r *http.Request) (*http.Response, error) {
		close(started)
		<-r.Context().Done()
		return nil, r.Context().Err()
	}))
	req := engine.ActionRequest{RequestID: 1, Type: "begin_download", URL: "https://example.invalid/sub"}
	if err := m.Dispatch(req); err != nil {
		t.Fatal(err)
	}
	done := make(chan error, 1)
	go func() { done <- m.Dispatch(engine.ActionRequest{Type: "fetch_download", RequestID: 1}) }()
	select {
	case <-started:
	case <-time.After(2 * time.Second):
		t.Fatal("download never started")
	}
	stop := make(chan error, 1)
	go func() { stop <- m.Stop() }()
	select {
	case err := <-stop:
		if err != nil {
			t.Fatal(err)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("stop waited for network")
	}
	assertReleased(t, addr)
	req.Type = "cancel_download"
	if err := m.Dispatch(req); err != nil {
		t.Fatal(err)
	}
	select {
	case err := <-done:
		if err == nil {
			t.Fatal("cancelled fetch succeeded")
		}
	case <-time.After(2 * time.Second):
		t.Fatal("download not cancelled")
	}
	req.Type = "commit_download"
	if m.Dispatch(req) == nil || len(readSnapshot(t, m).Profiles) != 1 {
		t.Fatal("cancelled result committed")
	}
}

func TestDownloadRequiresCommitAndCanOnlyBeAppliedOnce(t *testing.T) {
	m, _ := testManager(t)
	body := "proxies: [{name: Loopback, type: http, server: 127.0.0.1, port: 19888}]\nrules: [\"MATCH,DIRECT\"]"
	m.SetHTTPTransportForTest(roundTrip(func(r *http.Request) (*http.Response, error) {
		return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(body)), Header: http.Header{}}, nil
	}))
	do := func(action string, id int64, pid string) {
		t.Helper()
		if err := m.Dispatch(engine.ActionRequest{Type: action, RequestID: id, ProfileID: pid, URL: "https://example.invalid/test"}); err != nil {
			t.Fatal(err)
		}
	}
	do("begin_download", 1, "")
	do("fetch_download", 1, "")
	if len(readSnapshot(t, m).Profiles) != 0 {
		t.Fatal("published before commit")
	}
	do("commit_download", 1, "")
	if m.Dispatch(engine.ActionRequest{Type: "commit_download", RequestID: 1}) == nil {
		t.Fatal("replayed commit")
	}
	pid := readSnapshot(t, m).ActiveProfileID
	body = "invalid"
	do("begin_download", 2, pid)
	do("fetch_download", 2, pid)
	if m.Dispatch(engine.ActionRequest{Type: "commit_download", RequestID: 2}) == nil {
		t.Fatal("accepted invalid update")
	}
	s := readSnapshot(t, m)
	if s.Profiles[0].LastError == "" || s.ActiveProfileID != pid || len(s.ProxyGroups) == 0 {
		t.Fatal("lost previous config")
	}
	startLocal(t, m)
}

func TestHostManagedReloadStopsAndPreservesFinalCounters(t *testing.T) {
	m, _ := testManager(t)
	addFixture(t, m, "Initial")
	addFixture(t, m, "Other")
	addr := startLocal(t, m)
	if err := m.Stop(); err != nil {
		t.Fatal(err)
	}
	port, err := net.ResolveTCPAddr("tcp4", addr)
	if err != nil {
		t.Fatal(err)
	}
	opts := engine.StartOptions{HostManaged: true, MixedPort: port.Port, Mode: "rule"}
	if err := m.Start(opts); err != nil {
		t.Fatal(err)
	}
	statistic.DefaultManager.PushUploaded(1 << 33)
	statistic.DefaultManager.PushDownloaded(512)
	if err := m.SelectActiveProfile(readSnapshot(t, m).Profiles[1].ID); err != nil {
		t.Fatal(err)
	}
	running, tun, up, down := m.RuntimeStats()
	if running || tun || up != 1<<33 || down != 512 {
		t.Fatalf("stop stats: %t %t %d %d", running, tun, up, down)
	}
	assertReleased(t, addr)
	if err := m.Start(opts); err != nil {
		t.Fatal(err)
	}
	running, tun, up, down = m.RuntimeStats()
	if !running || tun || up != 0 || down != 0 {
		t.Fatalf("new session stats: %t %t %d %d", running, tun, up, down)
	}
}
