package engine

import (
	"bytes"
	"encoding/json"
	"fmt"
	"strings"
	"testing"
)

func TestPulseSkipsCatalogAndReturnsLogTailOrFullHistory(t *testing.T) {
	m := NewManager()
	m.logs.push(LogWire{ID: 1, Message: "first"})
	m.logs.push(LogWire{ID: 2, Message: "last"})
	for _, detailed := range []bool{false, true} {
		raw, err := m.PulseJSON(false, detailed)
		if err != nil {
			t.Fatal(err)
		}
		if bytes.Contains(raw, []byte("proxyGroups")) || bytes.Contains(raw, []byte("profiles")) {
			t.Fatalf("catalog on periodic path: %s", raw)
		}
		var p pulse
		if err := json.Unmarshal(raw, &p); err != nil {
			t.Fatal(err)
		}
		want := 1
		if detailed {
			want = 2
		}
		if p.LogCount != 2 || len(p.Logs) != want || p.Logs[want-1].ID != 2 {
			t.Fatalf("wrong log selection: %s", raw)
		}
	}
}

func TestThousandNodePreviewUsesCompactIndexAndInvalidatesOnDelete(t *testing.T) {
	m := NewManager()
	if err := m.Init(t.TempDir(), make([]byte, 32)); err != nil {
		t.Fatal(err)
	}
	var input strings.Builder
	input.WriteString("proxies:\n")
	for i := 0; i < 1000; i++ {
		fmt.Fprintf(&input, "  - {name: Node-%04d, type: http, server: 127.0.0.1, port: %d}\n", i, 20000+i)
	}
	if err := m.ImportLocalProfile("Bench", []byte(input.String())); err != nil {
		t.Fatal(err)
	}
	index := m.groupCache.index
	if index == nil || len(index.Names) != 1000 {
		t.Fatal("missing validated index")
	}
	raw, err := m.SnapshotJSON()
	if err != nil {
		t.Fatal(err)
	}
	var snapshot CoreSnapshot
	if err := json.Unmarshal(raw, &snapshot); err != nil {
		t.Fatal(err)
	}
	if len(snapshot.ProxyGroups) != 1 || len(snapshot.ProxyGroups[0].Nodes) != 1000 || m.groupCache.index != index {
		t.Fatal("preview lost nodes or parsed again")
	}
	if err := m.DeleteProfile(snapshot.ActiveProfileID); err != nil {
		t.Fatal(err)
	}
	if m.groupCache.index != nil {
		t.Fatal("deleted index retained")
	}
}

func TestLogBufferWrapOrderClearAndSteadyAllocations(t *testing.T) {
	m := NewManager()
	for i := 0; i < 3*maxCoreLogs+7; i++ {
		m.appendLogLocked("INFO", "core", "fixture")
	}
	saved := m.logs.snapshot()
	if len(saved) != maxCoreLogs || saved[0].ID != 2*maxCoreLogs+8 || m.logs.latest() != saved[len(saved)-1] {
		t.Fatal("unexpected log order after wrap")
	}
	for i, entry := range saved {
		if entry.ID != saved[0].ID+int64(i) {
			t.Fatal("non-contiguous log IDs")
		}
	}
	allocs := testing.AllocsPerRun(1000, func() { m.appendLogLocked("INFO", "core", "next") })
	if allocs != 0 {
		t.Fatalf("log append allocated %v objects", allocs)
	}
	if saved[0].Message != "fixture" {
		t.Fatal("prior snapshot mutated by write")
	}
	if err := m.Dispatch(ActionRequest{Type: "clear_logs"}); err != nil {
		t.Fatal(err)
	}
	if m.logs != (logBuffer{}) || m.logs.snapshot() == nil {
		t.Fatal("stale log references or null snapshot")
	}
}
