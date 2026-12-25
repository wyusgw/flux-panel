package service

import (
	"bufio"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/go-gost/core/listener"
	"github.com/go-gost/core/observer"
	"github.com/go-gost/core/observer/stats"
	xstats "github.com/wyusgw/flux-panel/fluxnode/x/observer/stats"
	"github.com/rs/xid"
)

func TestOutboxRestoresReportsInSequenceAndRemovesAcknowledgedFiles(t *testing.T) {
	oldReports, oldURL, oldCrypto := trafficReports, httpReportURL, httpAESCrypto
	defer func() {
		trafficReports, httpReportURL, httpAESCrypto = oldReports, oldURL, oldCrypto
	}()
	httpReportURL, httpAESCrypto = "http://fixture.invalid/flow/upload", nil
	directory := t.TempDir()
	if err := StartTrafficOutbox(directory); err != nil {
		t.Fatal(err)
	}
	spool := trafficReports.directory
	first := TrafficReportItem{N: "same-rule", D: 123, StreamID: xid.New().String(), Sequence: 1, SampledAtMs: 10}
	second := TrafficReportItem{N: first.N, D: 13, StreamID: first.StreamID, Sequence: 2, SampledAtMs: 20}
	for _, report := range []TrafficReportItem{second, first} {
		body, err := json.Marshal(report)
		if err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(filepath.Join(spool, report.fileName()), body, 0o600); err != nil {
			t.Fatal(err)
		}
	}

	arrived := make(chan TrafficReportItem, 2)
	transport := &http.Transport{DialContext: func(context.Context, string, string) (net.Conn, error) {
		client, peer := net.Pipe()
		go func() {
			defer peer.Close()
			req, err := http.ReadRequest(bufio.NewReader(peer))
			if err != nil {
				return
			}
			defer req.Body.Close()
			var report TrafficReportItem
			if err := json.NewDecoder(req.Body).Decode(&report); err != nil {
				return
			}
			arrived <- report
			_, _ = io.WriteString(peer, "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok")
		}()
		return client, nil
	}}
	oldTransport := reportTransport.Swap(transport)
	defer reportTransport.Store(oldTransport)
	if err := StartTrafficOutbox(directory); err != nil {
		t.Fatal(err)
	}
	for _, want := range []TrafficReportItem{first, second} {
		select {
		case got := <-arrived:
			if got != want {
				t.Fatalf("replayed %+v, want %+v", got, want)
			}
		case <-time.After(4 * time.Second):
			t.Fatalf("pending report %d was not replayed", want.Sequence)
		}
	}
	deadline := time.Now().Add(2 * time.Second)
	for {
		files, err := os.ReadDir(spool)
		if err != nil {
			t.Fatal(err)
		}
		if len(files) == 0 {
			return
		}
		if time.Now().After(deadline) {
			t.Fatalf("confirmed reports remained on disk: %v", files)
		}
		time.Sleep(10 * time.Millisecond)
	}
}

func TestOutboxReplaysPanelApprovedSpoolAfterTokenRotation(t *testing.T) {
	checkRotatedSpool(t, false)
}

func TestOutboxReplaysLocalSpoolAfterAddressAndTokenRotation(t *testing.T) {
	checkRotatedSpool(t, true)
}

func checkRotatedSpool(t *testing.T, localLink bool) {
	t.Helper()
	oldReports, oldURL, oldCrypto := trafficReports, httpReportURL, httpAESCrypto
	defer func() { trafficReports, httpReportURL, httpAESCrypto = oldReports, oldURL, oldCrypto }()
	httpReportURL, httpAESCrypto = "http://fixture.invalid/flow/upload?secret=rotated", nil
	root := t.TempDir()
	oldAddress := "fixture.invalid"
	if localLink {
		oldAddress = "previous-address.invalid"
	}
	oldIdentity := sha256.Sum256([]byte("http://" + oldAddress + "/flow/upload?secret=previous"))
	oldAlias := hex.EncodeToString(oldIdentity[:])
	oldDirectory := filepath.Join(root, oldAlias)
	if err := os.Mkdir(oldDirectory, 0o700); err != nil {
		t.Fatal(err)
	}
	expected := TrafficReportItem{N: "same-rule", D: 123, StreamID: xid.New().String(), Sequence: 1}
	body, err := json.Marshal(expected)
	if err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(oldDirectory, expected.fileName())
	if err := os.WriteFile(path, body, 0o600); err != nil {
		t.Fatal(err)
	}

	arrivals := make(chan bool, 1)
	transport := &http.Transport{DialContext: func(context.Context, string, string) (net.Conn, error) {
		client, peer := net.Pipe()
		go func() {
			defer peer.Close()
			req, err := http.ReadRequest(bufio.NewReader(peer))
			if err != nil {
				return
			}
			defer req.Body.Close()
			validToken := req.URL.Query().Get("secret") == "rotated"
			reply := "unauthorized"
			switch req.URL.Path {
			case "/flow/spool-aliases":
				if validToken && req.Method == http.MethodPost && req.URL.Query().Get("addr") == "fixture.invalid" {
					aliases, _ := json.Marshal([]string{oldAlias})
					reply = string(aliases)
				}
			case "/flow/upload":
				var got TrafficReportItem
				if validToken && json.NewDecoder(req.Body).Decode(&got) == nil && got == expected {
					reply = "ok"
				}
				arrivals <- reply == "ok"
			}
			fmt.Fprintf(peer, "HTTP/1.1 200 OK\r\nContent-Length: %d\r\nConnection: close\r\n\r\n%s", len(reply), reply)
		}()
		return client, nil
	}}
	oldTransport := reportTransport.Swap(transport)
	defer reportTransport.Store(oldTransport)
	if err := StartTrafficOutbox(root); err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 4*time.Second)
	defer cancel()
	if localLink {
		newIdentity := sha256.Sum256([]byte(httpReportURL))
		newDirectory := filepath.Join(root, hex.EncodeToString(newIdentity[:]))
		middleIdentity := sha256.Sum256([]byte("http://middle.invalid/flow/upload?secret=intermediate"))
		middleAlias := hex.EncodeToString(middleIdentity[:])
		middleDirectory := filepath.Join(root, middleAlias)
		if err := os.Mkdir(middleDirectory, 0o700); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(filepath.Join(middleDirectory, ".previous-spools"), []byte(oldAlias+"\n"), 0o600); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(filepath.Join(newDirectory, ".previous-spools"), []byte(middleAlias+"\n"), 0o600); err != nil {
			t.Fatal(err)
		}
		if err := StartTrafficOutbox(root); err != nil {
			t.Fatal(err)
		}
	} else {
		RestoreTrafficSpoolAliases(ctx)
	}
	select {
	case ok := <-arrivals:
		if !ok {
			t.Fatal("old spool was not replayed with the new token")
		}
	case <-ctx.Done():
		t.Fatal("rotated spool was not replayed")
	}
	for {
		_, err := os.Stat(path)
		if os.IsNotExist(err) {
			break
		}
		select {
		case <-ctx.Done():
			t.Fatal("acknowledged report remained in the old spool")
		case <-time.After(10 * time.Millisecond):
		}
	}
}

func TestOutboxKeepsMoreThan256ReportsOnDiskForOneStream(t *testing.T) {
	stream := xid.New().String()
	outbox := &trafficOutbox{directory: t.TempDir(), streams: map[string]pendingStream{
		stream: {first: 1},
	}}
	for sequence := uint64(1); sequence <= 300; sequence++ {
		report := TrafficReportItem{StreamID: stream, Sequence: sequence, D: 17}
		if err := outbox.save(report); err != nil {
			t.Fatalf("report %d: %v", sequence, err)
		}
		if _, err := os.Stat(filepath.Join(outbox.directory, report.fileName())); err != nil {
			t.Fatal(err)
		}
	}
	if pending := outbox.streams[stream]; pending.first != 1 || pending.last != 300 {
		t.Fatalf("unexpected pending range: %+v", pending)
	}
}

func TestOutboxWriteFailureDoesNotAdvanceStream(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "missing")
	outbox := &trafficOutbox{directory: dir, streams: make(map[string]pendingStream)}
	if err := outbox.save(TrafficReportItem{StreamID: xid.New().String(), Sequence: 1}); err == nil {
		t.Fatal("save unexpectedly succeeded")
	}
	if len(outbox.streams) != 0 {
		t.Fatal("failed disk write advanced the stream")
	}
}

func TestFullOutboxPreservesReportsUntilAcknowledged(t *testing.T) {
	stream := xid.New().String()
	first := TrafficReportItem{StreamID: stream, Sequence: 1, D: 17}
	second := TrafficReportItem{StreamID: stream, Sequence: 2, D: 17}
	for _, limit := range []string{"files", "bytes"} {
		t.Run(limit, func(t *testing.T) {
			outbox := &trafficOutbox{directory: t.TempDir(), streams: map[string]pendingStream{stream: {first: 1}}}
			if limit == "files" {
				outbox.pendingFiles = maxTrafficOutboxFiles - 1
			} else {
				data, err := json.Marshal(first)
				if err != nil {
					t.Fatal(err)
				}
				outbox.pendingBytes = maxTrafficOutboxBytes - int64(len(data))
			}
			if err := outbox.save(first); err != nil {
				t.Fatal(err)
			}
			if err := outbox.save(second); !errors.Is(err, errTrafficOutboxFull) {
				t.Fatalf("expected a full outbox, got %v", err)
			}
			if pending := outbox.streams[stream]; pending.last != first.Sequence {
				t.Fatalf("full outbox changed the pending sequence: %+v", pending)
			}
			firstPath := filepath.Join(outbox.directory, first.fileName())
			if _, err := os.Stat(firstPath); err != nil {
				t.Fatalf("pending report was removed: %v", err)
			}
			if err := outbox.removeAcknowledged(firstPath); err != nil {
				t.Fatal(err)
			}
			if err := outbox.save(second); err != nil {
				t.Fatalf("acknowledgment did not release capacity: %v", err)
			}
		})
	}
}

func TestRestoredSpoolUsesSharedCapacityOnce(t *testing.T) {
	stream := xid.New().String()
	previous := t.TempDir()
	report := TrafficReportItem{StreamID: stream, Sequence: 1, D: 17}
	path := filepath.Join(previous, report.fileName())
	data, err := json.Marshal(report)
	if err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, data, 0o600); err != nil {
		t.Fatal(err)
	}
	outbox := &trafficOutbox{directory: t.TempDir(), pendingBytes: maxTrafficOutboxBytes - int64(len(data)),
		streams: map[string]pendingStream{stream: {directory: previous, first: 1, last: 1}}}
	for i := 0; i < 2; i++ {
		if err := outbox.restore(previous); err != nil {
			t.Fatal(err)
		}
	}
	if outbox.pendingFiles != 1 || outbox.pendingBytes != maxTrafficOutboxBytes {
		t.Fatalf("unexpected recovered usage: %d files, %d bytes", outbox.pendingFiles, outbox.pendingBytes)
	}
	if err := outbox.save(TrafficReportItem{StreamID: xid.New().String(), Sequence: 1}); !errors.Is(err, errTrafficOutboxFull) {
		t.Fatalf("restored reports did not count toward shared capacity: %v", err)
	}
}

type retireTestListener struct {
	listener.Listener
	closed bool
}

func (l *retireTestListener) Close() error {
	l.closed = true
	return nil
}

type retireTestObserver struct{ observer.Observer }

func TestRetireSavesTrafficRecordedWhileConnectionsClose(t *testing.T) {
	oldOutbox := trafficReports
	defer func() { trafficReports = oldOutbox }()
	stream := xid.New().String()
	trafficReports = &trafficOutbox{directory: t.TempDir(), streams: map[string]pendingStream{
		stream: {first: 1},
	}}
	counters := xstats.NewStats(false).(*xstats.Stats)
	counters.EnableTrafficSamples()
	svc := &defaultService{
		name: "retiring", listener: &retireTestListener{}, status: &Status{stats: counters},
		options: options{observer: retireTestObserver{}}, trafficStream: stream,
	}
	conn, peer := net.Pipe()
	defer peer.Close()
	if !svc.trackConnection(&conn, func() {}) {
		t.Fatal("new service refused its connection")
	}
	go func() {
		defer svc.releaseConnection(&conn)
		_, _ = peer.Read(make([]byte, 1))
		counters.Add(stats.KindInputBytes, 17)
	}()

	if err := svc.Retire(); err != nil {
		t.Fatal(err)
	}
	if svc.trackConnection(&conn, func() {}) {
		t.Fatal("retired service accepted another connection")
	}
	want := TrafficReportItem{StreamID: stream, Sequence: 1}
	body, err := os.ReadFile(filepath.Join(trafficReports.directory, want.fileName()))
	if err != nil {
		t.Fatal(err)
	}
	var report TrafficReportItem
	if err := json.Unmarshal(body, &report); err != nil {
		t.Fatal(err)
	}
	if report.D != 17 || report.TrafficSamples == "" || counters.Get(stats.KindInputBytes) != 0 {
		t.Fatalf("final traffic was not durably acknowledged: %+v", report)
	}
}

func TestRetireKeepsListenerOnFailedFinalCheckpoint(t *testing.T) {
	oldOutbox := trafficReports
	t.Cleanup(func() { trafficReports = oldOutbox })
	directory := filepath.Join(t.TempDir(), "missing")
	trafficReports = &trafficOutbox{directory: directory, streams: make(map[string]pendingStream)}
	counters := xstats.NewStats(false).(*xstats.Stats)
	listener := &retireTestListener{}
	svc := &defaultService{
		name: "retire-rollback", listener: listener, status: &Status{stats: counters},
		options: options{observer: retireTestObserver{}},
	}
	conn, peer := net.Pipe()
	defer peer.Close()
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	if !svc.trackConnection(&conn, cancel) {
		t.Fatal("new service refused its connection")
	}
	go func() {
		defer svc.releaseConnection(&conn)
		<-ctx.Done()
		counters.Add(stats.KindInputBytes, 17)
	}()
	if err := svc.Retire(); err == nil {
		t.Fatal("expected final checkpoint to fail")
	}
	if listener.closed || counters.Get(stats.KindInputBytes) != 17 {
		t.Fatal("failed retirement closed the listener or lost counters")
	}
	replacement, client := net.Pipe()
	defer replacement.Close()
	defer client.Close()
	if !svc.trackConnection(&replacement, func() {}) {
		t.Fatal("listener still refuses connections after rollback")
	}
	svc.releaseConnection(&replacement)
	if err := os.Mkdir(directory, 0o700); err != nil {
		t.Fatal(err)
	}
	if err := svc.Retire(); err != nil {
		t.Fatal(err)
	}
	if !listener.closed || counters.Get(stats.KindInputBytes) != 0 {
		t.Fatal("successful retry did not close the listener and save the counters")
	}
}

func TestPreparePauseKeepsAnEstablishedConnectionWhenStorageIsUnavailable(t *testing.T) {
	oldOutbox := trafficReports
	t.Cleanup(func() { trafficReports = oldOutbox })
	trafficReports = &trafficOutbox{directory: filepath.Join(t.TempDir(), "missing")}
	listener := &retireTestListener{}
	svc := &defaultService{
		name: "pause", listener: listener, status: &Status{stats: xstats.NewStats(false)},
		options: options{observer: retireTestObserver{}},
	}
	conn, peer := net.Pipe()
	defer conn.Close()
	defer peer.Close()
	if !svc.trackConnection(&conn, func() {}) {
		t.Fatal("service refused its connection")
	}
	defer svc.releaseConnection(&conn)

	// Storage must be checked even when an established connection has sent no bytes.
	if finish, err := svc.PreparePause(); err == nil {
		_ = finish(false)
		t.Fatal("pause preparation accepted unavailable storage")
	}
	if listener.closed || svc.retiring {
		t.Fatal("failed preparation stopped the service")
	}
	if err := peer.SetWriteDeadline(time.Now().Add(time.Second)); err != nil {
		t.Fatal(err)
	}
	result := make(chan error, 1)
	go func() {
		_, err := peer.Write([]byte{42})
		result <- err
	}()
	if err := conn.SetReadDeadline(time.Now().Add(time.Second)); err != nil {
		t.Fatal(err)
	}
	buf := make([]byte, 1)
	if n, err := conn.Read(buf); err != nil || n != 1 || buf[0] != 42 {
		t.Fatalf("the established connection no longer transfers traffic: %d, %v", n, err)
	}
	if err := <-result; err != nil {
		t.Fatal(err)
	}
}

func TestCommittedPauseCanRetryItsLastCheckpoint(t *testing.T) {
	oldOutbox := trafficReports
	t.Cleanup(func() { trafficReports = oldOutbox })
	stream := xid.New().String()
	trafficReports = &trafficOutbox{directory: t.TempDir(), streams: map[string]pendingStream{stream: {first: 1}}}
	counters := xstats.NewStats(false)
	listener := &retireTestListener{}
	svc := &defaultService{
		name: "pause-retry", listener: listener, status: &Status{stats: counters}, trafficStream: stream,
		options: options{observer: retireTestObserver{}},
	}
	finish, err := svc.PreparePause()
	if err != nil {
		t.Fatal(err)
	}
	// Accept one last sample, then inject a storage failure after committing the pause.
	counters.Add(stats.KindInputBytes, 17)
	trafficReports.directory = filepath.Join(trafficReports.directory, "missing")
	if err := finish(true); err == nil || !listener.closed || counters.Get(stats.KindInputBytes) != 17 {
		t.Fatalf("committed pause failed to retain the last sample: %v", err)
	}
	if err := svc.FlushPausedTraffic(); err == nil {
		t.Fatal("retry reported success while storage was unavailable")
	}
	if err := os.Mkdir(trafficReports.directory, 0o700); err != nil {
		t.Fatal(err)
	}
	if err := svc.FlushPausedTraffic(); err != nil || counters.Get(stats.KindInputBytes) != 0 {
		t.Fatalf("retry did not save the remaining traffic: %v", err)
	}
}

func TestTLSReportsReuseLegacySpool(t *testing.T) {
	reports, upload, config, aes := trafficReports, httpReportURL, configReportURL, httpAESCrypto
	defer func() { trafficReports, httpReportURL, configReportURL, httpAESCrypto = reports, upload, config, aes }()
	root := t.TempDir()
	SetHTTPReportURL("panel.test", "test-token")
	if err := StartTrafficOutbox(root); err != nil {
		t.Fatal(err)
	}
	legacy := trafficReports.directory
	SetHTTPReportURL("https://panel.test", "test-token")
	if httpReportURL != "https://panel.test/flow/upload?secret=test-token" || configReportURL != "https://panel.test/flow/config?secret=test-token" {
		t.Fatal("TLS reporting endpoints not configured")
	}
	if err := StartTrafficOutbox(root); err != nil {
		t.Fatal(err)
	}
	if trafficReports.directory != legacy {
		t.Fatal("switching to TLS lost the original spool directory")
	}
}
