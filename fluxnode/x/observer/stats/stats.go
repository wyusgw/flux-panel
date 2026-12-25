package stats

import (
	"slices"
	"sync"
	"sync/atomic"
	"time"

	"github.com/go-gost/core/observer"
	"github.com/go-gost/core/observer/stats"
)

const maxTrafficSamples = 8192

type Stats struct {
	updated             atomic.Bool
	totalConns          atomic.Uint64
	currentConns        atomic.Uint64
	inputBytes          atomic.Uint64
	outputBytes         atomic.Uint64
	totalErrs           atomic.Uint64
	observerInputBytes  atomic.Uint64
	observerOutputBytes atomic.Uint64
	resetTraffic        bool
	trackTraffic        atomic.Bool
	trafficMu           sync.Mutex
	trafficSamples      []TrafficSample
	trafficTotalsOnly   bool
	trafficGeneration   uint64
}

type TrafficSample struct {
	AtMs   int64
	Input  uint64
	Output uint64
}

type TrafficSnapshot struct {
	Input, Output uint64
	Samples       []TrafficSample
	generation    uint64
}

func NewStats(resetTraffic bool) stats.Stats {
	return &Stats{
		resetTraffic: resetTraffic,
	}
}

func (s *Stats) Add(kind stats.Kind, n int64) {
	if s == nil {
		return
	}
	switch kind {
	case stats.KindTotalConns:
		if n > 0 {
			s.totalConns.Add(uint64(n))
		}
	case stats.KindCurrentConns:
		s.currentConns.Add(uint64(n))
	case stats.KindInputBytes:
		s.addTraffic(uint64(n), true)
		s.observerInputBytes.Add(uint64(n))
	case stats.KindOutputBytes:
		s.addTraffic(uint64(n), false)
		s.observerOutputBytes.Add(uint64(n))
	case stats.KindTotalErrs:
		if n > 0 {
			s.totalErrs.Add(uint64(n))
		}
	}
	s.updated.Store(true)
}

func (s *Stats) EnableTrafficSamples() {
	s.trackTraffic.Store(true)
}

func (s *Stats) addTraffic(bytes uint64, input bool) {
	if s.trackTraffic.Load() && bytes != 0 {
		s.trafficMu.Lock()
		defer s.trafficMu.Unlock()
		if !s.trafficTotalsOnly {
			s.addTrafficSample(time.Now().UnixMilli(), bytes, input)
		}
	}
	if input {
		s.inputBytes.Add(bytes)
	} else {
		s.outputBytes.Add(bytes)
	}
}

func (s *Stats) addTrafficSample(at int64, bytes uint64, input bool) {
	if len(s.trafficSamples) == 0 || at > s.trafficSamples[len(s.trafficSamples)-1].AtMs {
		if len(s.trafficSamples) == maxTrafficSamples {
			// Keep exact totals over the pending interval without retaining unbounded timestamps.
			s.trafficSamples = nil
			s.trafficTotalsOnly = true
			return
		}
		s.trafficSamples = append(s.trafficSamples, TrafficSample{AtMs: at})
	}
	sample := &s.trafficSamples[len(s.trafficSamples)-1]
	if input {
		sample.Input += bytes
	} else {
		sample.Output += bytes
	}
}

func (s *Stats) SnapshotTraffic() TrafficSnapshot {
	s.trafficMu.Lock()
	defer s.trafficMu.Unlock()
	return TrafficSnapshot{
		Input: s.inputBytes.Load(), Output: s.outputBytes.Load(),
		Samples: slices.Clone(s.trafficSamples), generation: s.trafficGeneration,
	}
}

func (s *Stats) AcknowledgeSnapshot(snapshot TrafficSnapshot) {
	s.trafficMu.Lock()
	defer s.trafficMu.Unlock()
	if snapshot.generation != s.trafficGeneration {
		return
	}
	s.AcknowledgeTraffic(snapshot.Input, snapshot.Output)
	if s.trafficTotalsOnly {
		s.trafficTotalsOnly = s.inputBytes.Load() != 0 || s.outputBytes.Load() != 0
		return
	}
	if n := len(snapshot.Samples); n != 0 {
		last := &s.trafficSamples[n-1]
		last.Input -= snapshot.Samples[n-1].Input
		last.Output -= snapshot.Samples[n-1].Output
		if last.Input != 0 || last.Output != 0 {
			n--
		}
		s.trafficSamples = s.trafficSamples[n:]
		if len(s.trafficSamples) == 0 {
			s.trafficSamples = nil
		}
	}
}

func (s *Stats) Get(kind stats.Kind) uint64 {
	if s == nil {
		return 0
	}

	switch kind {
	case stats.KindTotalConns:
		return s.totalConns.Load()
	case stats.KindCurrentConns:
		return s.currentConns.Load()
	case stats.KindInputBytes:
		return s.inputBytes.Load() // 只获取，不自动清零
	case stats.KindOutputBytes:
		return s.outputBytes.Load() // 只获取，不自动清零
	case stats.KindTotalErrs:
		return s.totalErrs.Load()
	}
	return 0
}

func (s *Stats) AcknowledgeTraffic(inputBytes, outputBytes uint64) {
	s.inputBytes.Add(-inputBytes)
	s.outputBytes.Add(-outputBytes)
}

// ObserverTraffic is independent of the counters acknowledged by the panel reporter.
func (s *Stats) ObserverTraffic() (inputBytes, outputBytes uint64) {
	if s.resetTraffic {
		return s.observerInputBytes.Swap(0), s.observerOutputBytes.Swap(0)
	}
	return s.observerInputBytes.Load(), s.observerOutputBytes.Load()
}

func (s *Stats) Reset() {
	s.trafficMu.Lock()
	defer s.trafficMu.Unlock()
	s.trafficSamples = nil
	s.trafficTotalsOnly = false
	s.trafficGeneration++
	s.updated.Store(false)
	s.totalConns.Store(0)
	s.currentConns.Store(0)
	s.inputBytes.Store(0)
	s.outputBytes.Store(0)
	s.observerInputBytes.Store(0)
	s.observerOutputBytes.Store(0)
	s.totalErrs.Store(0)
}

func (s *Stats) IsUpdated() bool {
	return s.updated.Swap(false)
}

type StatsEvent struct {
	Kind    string
	Service string
	Client  string

	TotalConns   uint64
	CurrentConns uint64
	InputBytes   uint64
	OutputBytes  uint64
	TotalErrs    uint64
}

func (StatsEvent) Type() observer.EventType {
	return observer.EventStats
}
