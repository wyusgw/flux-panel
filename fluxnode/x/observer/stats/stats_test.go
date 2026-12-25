package stats

import (
	"testing"
	"time"

	"github.com/go-gost/core/observer/stats"
)

func TestAcknowledgeTrafficKeepsBytesAddedAfterSnapshot(t *testing.T) {
	counters := NewStats(true).(*Stats)
	counters.Add(stats.KindInputBytes, 200)
	counters.Add(stats.KindOutputBytes, 300)
	in := counters.Get(stats.KindInputBytes)
	out := counters.Get(stats.KindOutputBytes)

	counters.Add(stats.KindInputBytes, 25)
	counters.Add(stats.KindOutputBytes, 45)
	counters.AcknowledgeTraffic(in, out)

	if got := counters.Get(stats.KindInputBytes); got != 25 {
		t.Fatalf("unreported input bytes = %d, want 25", got)
	}
	if got := counters.Get(stats.KindOutputBytes); got != 45 {
		t.Fatalf("unreported output bytes = %d, want 45", got)
	}
}

func TestPanelAcknowledgementDoesNotClearObserverTraffic(t *testing.T) {
	counters := NewStats(true).(*Stats)
	counters.Add(stats.KindInputBytes, 20)
	counters.Add(stats.KindOutputBytes, 30)
	counters.AcknowledgeTraffic(20, 30)
	counters.Add(stats.KindInputBytes, 5)

	if in, out := counters.ObserverTraffic(); in != 25 || out != 30 {
		t.Fatalf("observer got %d/%d, want 25/30", in, out)
	}
	if in, out := counters.ObserverTraffic(); in != 0 || out != 0 {
		t.Fatalf("observer interval did not reset: %d/%d", in, out)
	}
	if pending := counters.Get(stats.KindInputBytes); pending != 5 {
		t.Fatalf("observer read changed pending panel traffic: %d", pending)
	}
}

func TestTrafficSnapshotKeepsTimestampedBytesAddedWhileSaving(t *testing.T) {
	counters := NewStats(false).(*Stats)
	counters.EnableTrafficSamples()
	counters.Add(stats.KindInputBytes, 30)
	counters.Add(stats.KindOutputBytes, 15)
	snapshot := counters.SnapshotTraffic()

	counters.Add(stats.KindInputBytes, 17)
	counters.Add(stats.KindOutputBytes, 12)
	counters.AcknowledgeSnapshot(snapshot)

	pending := counters.SnapshotTraffic()
	var input, output uint64
	for _, sample := range pending.Samples {
		input += sample.Input
		output += sample.Output
	}
	if pending.Input != 17 || pending.Output != 12 || input != 17 || output != 12 {
		t.Fatalf("checkpoint changed unreported sample totals: %+v", pending)
	}
}

func TestTrafficSamplesStayBoundedUntilPendingTotalsAreAcknowledged(t *testing.T) {
	counters := NewStats(false).(*Stats)
	counters.EnableTrafficSamples()
	start := time.Now().Add(-time.Minute).UnixMilli()
	for i := 0; i < maxTrafficSamples; i++ {
		counters.addTrafficSample(start+int64(i), 1, true)
	}
	counters.inputBytes.Store(maxTrafficSamples)
	precise := counters.SnapshotTraffic()
	if len(precise.Samples) != maxTrafficSamples {
		t.Fatalf("expected exact samples up to the limit, got %d", len(precise.Samples))
	}

	counters.Add(stats.KindInputBytes, 4)
	counters.AcknowledgeSnapshot(precise)
	counters.Add(stats.KindOutputBytes, 7)
	pending := counters.SnapshotTraffic()
	if pending.Input != 4 || pending.Output != 7 || len(pending.Samples) != 0 {
		t.Fatalf("sample overflow lost pending totals or retained samples: %+v", pending)
	}

	counters.AcknowledgeSnapshot(pending)
	counters.Add(stats.KindInputBytes, 9)
	resumed := counters.SnapshotTraffic()
	if resumed.Input != 9 || len(resumed.Samples) != 1 || resumed.Samples[0].Input != 9 {
		t.Fatalf("samples did not resume after the outbox accepted the pending totals: %+v", resumed)
	}
}
