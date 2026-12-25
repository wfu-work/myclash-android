package engine

// The manager lock protects this ring. Only ordered snapshots escape the lock.
type logBuffer struct {
	entries [maxCoreLogs]LogWire
	next    int
	count   int
}

func (b *logBuffer) push(entry LogWire) {
	b.entries[b.next] = entry
	b.next = (b.next + 1) % maxCoreLogs
	if b.count < maxCoreLogs {
		b.count++
	}
}

func (b *logBuffer) latest() LogWire {
	if b.count == 0 {
		return LogWire{}
	}
	return b.entries[(b.next+maxCoreLogs-1)%maxCoreLogs]
}

func (b *logBuffer) snapshot() []LogWire {
	out := make([]LogWire, b.count)
	start := (b.next + maxCoreLogs - b.count) % maxCoreLogs
	n := copy(out, b.entries[start:])
	copy(out[n:], b.entries[:b.next])
	return out
}
