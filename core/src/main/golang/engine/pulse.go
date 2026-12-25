package engine

import (
	"encoding/json"
	"sort"
	"strings"

	"github.com/metacubex/mihomo/tunnel/statistic"
)

// The per-second path must never parse a profile or enumerate proxy groups.
type pulse struct {
	ConnectionCount int              `json:"connectionCount"`
	LogCount        int              `json:"logCount"`
	Logs            []LogWire        `json:"logs,omitempty"`
	Connections     []ConnectionWire `json:"connections,omitempty"`
	Counters        []trafficCounter `json:"counters,omitempty"`
	GoHeapBytes     int64            `json:"goHeapBytes"`
}

type trafficCounter struct {
	ID    string `json:"id"`
	UID   int    `json:"uid"`
	Start int64  `json:"startEpochMs"`
	Up    int64  `json:"uploadBytes"`
	Down  int64  `json:"downloadBytes"`
}

func (m *Manager) PulseJSON(connections, logs bool) ([]byte, error) {
	m.mu.RLock()
	running := m.running
	p := pulse{LogCount: m.logs.count}
	if logs {
		p.Logs = m.logs.snapshot()
	} else if p.LogCount > 0 {
		p.Logs = []LogWire{m.logs.latest()}
	}
	m.mu.RUnlock()
	if running && connections {
		p.Connections = liveConnections()
		p.ConnectionCount = len(p.Connections)
	} else if running {
		statistic.DefaultManager.Range(func(tracker statistic.Tracker) bool {
			tr := tracker.Info()
			if tr == nil || tr.Metadata == nil {
				return true
			}
			p.ConnectionCount++
			// Traffic with no Android owner is already accounted for by the session totals.
			if uid := tr.Metadata.Uid; uid > 0 {
				p.Counters = append(p.Counters, trafficCounter{
					tr.UUID.String(), int(uid), tr.Start.UnixMilli(), tr.UploadTotal.Load(), tr.DownloadTotal.Load(),
				})
			}
			return true
		})
	}
	p.GoHeapBytes = readHeapBytesLockFree()
	return json.Marshal(p)
}

func liveConnections() []ConnectionWire {
	snap := statistic.DefaultManager.Snapshot()
	conns := make([]ConnectionWire, 0, len(snap.Connections))
	for _, tr := range snap.Connections {
		if tr == nil || tr.Metadata == nil {
			continue
		}
		host := tr.Metadata.Host
		if host == "" && tr.Metadata.SniffHost != "" {
			host = tr.Metadata.SniffHost
		}
		if host == "" && tr.Metadata.DstIP.IsValid() {
			host = tr.Metadata.DstIP.String()
		}
		dstIP := ""
		if tr.Metadata.DstIP.IsValid() {
			dstIP = tr.Metadata.DstIP.String()
		}
		ruleDesc := tr.Rule
		if tr.RulePayload != "" {
			ruleDesc = tr.Rule + "(" + tr.RulePayload + ")"
		}
		uid := -1
		if tr.Metadata.Uid > 0 {
			uid = int(tr.Metadata.Uid)
		}
		conns = append(conns, ConnectionWire{
			ID:              tr.UUID.String(),
			Network:         strings.ToUpper(tr.Metadata.NetWork.String()),
			SourceIPPort:    tr.Metadata.SourceAddress(),
			Host:            host,
			DestinationPort: int(tr.Metadata.DstPort),
			DestinationIP:   dstIP,
			Rule:            ruleDesc,
			Chains:          append([]string{}, tr.Chain...),
			UploadBytes:     tr.UploadTotal.Load(),
			DownloadBytes:   tr.DownloadTotal.Load(),
			StartEpochMs:    tr.Start.UnixMilli(),
			UID:             uid,
		})
	}
	sort.Slice(conns, func(i, j int) bool {
		if conns[i].StartEpochMs == conns[j].StartEpochMs {
			return conns[i].ID < conns[j].ID
		}
		return conns[i].StartEpochMs > conns[j].StartEpochMs
	})

	return conns
}
