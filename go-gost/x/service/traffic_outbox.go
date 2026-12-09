package service

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/go-gost/core/logger"
	"github.com/rs/xid"
)

type pendingStream struct {
	directory string
	first     uint64
	last      uint64
}

const (
	maxTrafficOutboxFiles = 4096
	maxTrafficOutboxBytes = 64 << 20
)

var errTrafficOutboxFull = errors.New("流量补送目录已满，等待面板确认已有报告")

type trafficOutbox struct {
	directory    string
	mu           sync.Mutex
	streams      map[string]pendingStream
	loaded       map[string]bool
	pendingFiles int
	pendingBytes int64
}

var trafficReports *trafficOutbox

// StartTrafficOutbox loads unacknowledged reports before the node starts serving traffic.
func StartTrafficOutbox(directory string) error {
	// Keep the legacy spool identity when the same node switches transport to TLS.
	identityURL := httpReportURL
	if hostAndPath, secure := strings.CutPrefix(identityURL, "https://"); secure {
		identityURL = "http://" + hostAndPath
	}
	identity := sha256.Sum256([]byte(identityURL))
	directory = filepath.Join(directory, hex.EncodeToString(identity[:]))
	if err := os.MkdirAll(directory, 0o700); err != nil {
		return err
	}
	outbox := &trafficOutbox{directory: directory, streams: make(map[string]pendingStream)}
	if err := outbox.restore(directory); err != nil {
		return err
	}
	if err := outbox.restoreLinkedSpools(directory); err != nil {
		return err
	}
	trafficReports = outbox
	return nil
}

func (o *trafficOutbox) restore(directory string) error {
	o.mu.Lock()
	defer o.mu.Unlock()
	if o.loaded[directory] {
		return nil
	}

	dir, err := os.Open(directory)
	if err != nil {
		return err
	}
	defer dir.Close()

	streams := make(map[string]pendingStream)
	var count int
	var size int64
	for {
		files, err := dir.Readdirnames(256)
		for _, name := range files {
			stream, sequence, valid := reportFileIdentity(name)
			if !valid {
				continue
			}
			info, statErr := os.Stat(filepath.Join(directory, name))
			if os.IsNotExist(statErr) {
				continue
			}
			if statErr != nil {
				return statErr
			}
			count++
			size += info.Size()

			pending, exists := streams[stream]
			if !exists {
				pending = pendingStream{directory: directory, first: sequence, last: sequence}
			} else {
				pending.first = min(pending.first, sequence)
				pending.last = max(pending.last, sequence)
			}
			streams[stream] = pending
		}
		if err == io.EOF {
			break
		}
		if err != nil {
			return err
		}
	}
	if o.loaded == nil {
		o.loaded = make(map[string]bool)
	}
	o.loaded[directory] = true
	o.pendingFiles += count
	o.pendingBytes += size
	for stream, pending := range streams {
		if _, active := o.streams[stream]; !active {
			o.streams[stream] = pending
			go o.send(stream)
		}
	}
	return nil
}

// Links are written by the installer after checking the previous local credential.
// Load their chains before contacting the panel, so repeated offline rotations are recoverable.
func (o *trafficOutbox) restoreLinkedSpools(directory string) error {
	root := filepath.Dir(o.directory)
	seen := map[string]bool{directory: true, o.directory: true}
	pending := []string{directory}
	for len(pending) > 0 {
		from := pending[len(pending)-1]
		pending = pending[:len(pending)-1]
		aliases, err := os.ReadFile(filepath.Join(from, ".previous-spools"))
		if os.IsNotExist(err) {
			continue
		}
		if err != nil {
			return err
		}
		for _, alias := range strings.Fields(string(aliases)) {
			if !validSpoolAlias(alias) {
				continue
			}
			previous := filepath.Join(root, alias)
			if seen[previous] {
				continue
			}
			seen[previous] = true
			if err := o.restore(previous); err != nil && !os.IsNotExist(err) {
				return err
			}
			pending = append(pending, previous)
		}
	}
	return nil
}

func validSpoolAlias(alias string) bool {
	if len(alias) != sha256.Size*2 {
		return false
	}
	_, err := hex.DecodeString(alias)
	return err == nil
}

// RestoreTrafficSpoolAliases registers this node's current spool and resumes directories
// previously associated with the same node, even when the panel was offline at startup.
func RestoreTrafficSpoolAliases(ctx context.Context) {
	outbox := trafficReports
	endpoint, err := url.Parse(httpReportURL)
	if outbox == nil || err != nil {
		return
	}
	query := endpoint.Query()
	query.Set("addr", endpoint.Host)
	endpoint.RawQuery = query.Encode()
	endpoint.Path = "/flow/spool-aliases"

	for {
		if outbox.restorePanelAliases(ctx, endpoint.String()) {
			return
		}
		timer := time.NewTimer(30 * time.Second)
		select {
		case <-ctx.Done():
			timer.Stop()
			return
		case <-timer.C:
		}
	}
}

func (o *trafficOutbox) restorePanelAliases(ctx context.Context, endpoint string) bool {
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, nil)
	if err != nil {
		return false
	}
	client := &http.Client{Timeout: 5 * time.Second, Transport: currentReportTransport()}
	response, err := client.Do(req)
	if err != nil {
		return false
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusOK {
		return false
	}
	var aliases []string
	if err := json.NewDecoder(io.LimitReader(response.Body, 1<<20)).Decode(&aliases); err != nil {
		return false
	}

	complete := true
	for _, alias := range aliases {
		if !validSpoolAlias(alias) {
			continue
		}
		directory := filepath.Join(filepath.Dir(o.directory), alias)
		if directory != o.directory {
			if err := o.restore(directory); err != nil && !os.IsNotExist(err) {
				complete = false
			}
			if err := o.restoreLinkedSpools(directory); err != nil {
				complete = false
			}
		}
	}
	return complete
}

func reportFileIdentity(name string) (string, uint64, bool) {
	stem, ok := strings.CutSuffix(name, ".json")
	if !ok || len(stem) != 41 || stem[20] != '-' {
		return "", 0, false
	}
	stream := stem[:20]
	_, streamErr := xid.FromString(stream)
	sequence, err := strconv.ParseUint(stem[21:], 10, 64)
	return stream, sequence, streamErr == nil && err == nil && sequence > 0
}

func (report TrafficReportItem) fileName() string {
	return fmt.Sprintf("%s-%020d.json", report.StreamID, report.Sequence)
}

func (o *trafficOutbox) checkWritable() error {
	o.mu.Lock()
	defer o.mu.Unlock()
	if o.pendingFiles >= maxTrafficOutboxFiles || o.pendingBytes >= maxTrafficOutboxBytes {
		return errTrafficOutboxFull
	}

	file, err := os.CreateTemp(o.directory, ".report-check-*")
	if err != nil {
		return err
	}
	defer os.Remove(file.Name())
	defer file.Close()
	if _, err := file.Write([]byte{0}); err != nil {
		return err
	}
	if err := file.Sync(); err != nil {
		return err
	}
	if err := file.Close(); err != nil {
		return err
	}
	return syncDirectory(o.directory)
}

func (o *trafficOutbox) save(report TrafficReportItem) error {
	data, err := json.Marshal(report)
	if err != nil {
		return err
	}
	path := filepath.Join(o.directory, report.fileName())
	o.mu.Lock()
	defer o.mu.Unlock()
	var previousSize int64
	additionalFiles := 1
	if info, statErr := os.Stat(path); statErr == nil {
		previousSize = info.Size()
		additionalFiles = 0
	} else if !os.IsNotExist(statErr) {
		return statErr
	}
	additionalBytes := int64(len(data)) - previousSize
	if (additionalFiles > 0 && o.pendingFiles >= maxTrafficOutboxFiles) ||
		(additionalBytes > 0 && additionalBytes > maxTrafficOutboxBytes-o.pendingBytes) {
		return errTrafficOutboxFull
	}

	file, err := os.CreateTemp(o.directory, ".report-*")
	if err != nil {
		return err
	}
	defer os.Remove(file.Name())
	defer file.Close()
	if _, err := file.Write(data); err != nil {
		return err
	}
	if err := file.Sync(); err != nil {
		return err
	}
	if err := file.Close(); err != nil {
		return err
	}
	if err := os.Rename(file.Name(), path); err != nil {
		return err
	}
	o.pendingFiles += additionalFiles
	o.pendingBytes += additionalBytes
	if err := syncDirectory(o.directory); err != nil {
		return err
	}

	stream := report.StreamID
	pending, running := o.streams[stream]
	if !running {
		pending.directory = o.directory
		pending.first = report.Sequence
		go o.send(stream)
	}
	pending.last = report.Sequence
	o.streams[stream] = pending
	return nil
}

func syncDirectory(path string) error {
	dir, err := os.Open(path)
	if err != nil {
		return err
	}
	defer dir.Close()
	return dir.Sync()
}

func (o *trafficOutbox) removeAcknowledged(path string) error {
	o.mu.Lock()
	defer o.mu.Unlock()
	info, err := os.Stat(path)
	if os.IsNotExist(err) {
		return nil
	}
	if err != nil {
		return err
	}
	if err := os.Remove(path); err != nil {
		return err
	}
	o.pendingFiles--
	o.pendingBytes -= info.Size()
	return nil
}

func (o *trafficOutbox) send(stream string) {
	var retrying bool
	for {
		o.mu.Lock()
		pending := o.streams[stream]
		o.mu.Unlock()

		report := TrafficReportItem{StreamID: stream, Sequence: pending.first}
		path := filepath.Join(pending.directory, report.fileName())
		data, err := os.ReadFile(path)
		switch {
		case os.IsNotExist(err):
			err = nil // A gap can occur when an acknowledged file was removed.
		case err == nil:
			err = json.Unmarshal(data, &report)
			if err != nil || report.StreamID != stream || report.Sequence != pending.first {
				if log := logger.Default(); log != nil {
					log.Warnf("无法读取待补送流量 %s，原文件已保留", path)
				}
				err = nil
				break
			}
			var ok bool
			ok, err = sendTrafficReport(context.Background(), report)
			if err == nil && ok {
				err = o.removeAcknowledged(path)
			} else if err == nil {
				err = fmt.Errorf("面板未确认流量上报")
			}
		}
		if err != nil {
			if !retrying {
				if log := logger.Default(); log != nil {
					log.Warnf("流量上报将重试，服务 %s: %v", report.N, err)
				}
			}
			retrying = true
			time.Sleep(2 * time.Second)
			continue
		}
		retrying = false
		o.mu.Lock()
		pending = o.streams[stream]
		if pending.first == pending.last {
			delete(o.streams, stream)
			o.mu.Unlock()
			return
		}
		pending.first++
		o.streams[stream] = pending
		o.mu.Unlock()
	}
}
