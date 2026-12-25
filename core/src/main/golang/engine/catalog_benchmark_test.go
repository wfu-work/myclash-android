package engine_test

import (
	"encoding/json"
	"fmt"
	"strings"
	"testing"

	"myclashcore/engine"
)

// Keep this fixture identical to RuntimeBenchmarkTest so the same test can
// also run against a checkout from before page subscriptions were added.
func catalogFixture() []byte {
	var yaml strings.Builder
	yaml.WriteString("proxies:\n")
	names := make([]string, 1000)
	for i := range names {
		names[i] = fmt.Sprintf("Node-%d-%x", i, uint32(i)*1640531527)
		fmt.Fprintf(&yaml, "  - {name: %s, type: http, server: 127.0.0.1, port: %d}\n", names[i], 20000+i)
	}
	fmt.Fprintf(&yaml, "proxy-groups:\n  - {name: Bench, type: select, proxies: [DIRECT, %s]}\nrules:\n  - MATCH,Bench\n", strings.Join(names, ", "))
	return []byte(yaml.String())
}

func BenchmarkCatalogImportAndPreview1000(b *testing.B) {
	m := engine.NewManager()
	if err := m.Init(b.TempDir(), make([]byte, 32)); err != nil {
		b.Fatal(err)
	}
	yaml := catalogFixture()
	b.ReportAllocs()
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		if err := m.ImportLocalProfile("Bench", yaml); err != nil {
			b.Fatal(err)
		}
		data, err := m.SnapshotJSON()
		if err != nil {
			b.Fatal(err)
		}
		b.StopTimer()
		var state engine.CoreSnapshot
		if err := json.Unmarshal(data, &state); err != nil {
			b.Fatal(err)
		}
		if len(state.ProxyGroups) != 1 || len(state.ProxyGroups[0].Nodes) != 1001 {
			b.Fatal("incomplete preview")
		}
		if err := m.DeleteProfile(state.ActiveProfileID); err != nil {
			b.Fatal(err)
		}
		b.StartTimer()
	}
}
