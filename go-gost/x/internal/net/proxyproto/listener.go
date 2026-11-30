package proxyproto

import (
	"net"
	"sync"
	"time"

	proxyproto "github.com/pires/go-proxyproto"
)

func WrapListener(ppv int, ln net.Listener, readHeaderTimeout time.Duration) net.Listener {
	if ppv <= 0 {
		return ln
	}

	return &proxyproto.Listener{
		Listener:          ln,
		ReadHeaderTimeout: readHeaderTimeout,
	}
}

// Maximum number of connections undergoing header validation for one listener.
const maxHeaderReaders = 64

func RequireHeader(ln net.Listener, readHeaderTimeout time.Duration) net.Listener {
	return &requiredListener{
		Listener: &proxyproto.Listener{
			Listener:          ln,
			ReadHeaderTimeout: readHeaderTimeout,
			Policy:            func(net.Addr) (proxyproto.Policy, error) { return proxyproto.REQUIRE, nil },
		},
		ready: make(chan acceptResult),
		done:  make(chan struct{}),
	}
}

type acceptResult struct {
	conn net.Conn
	err  error
}

type requiredListener struct {
	net.Listener
	start    sync.Once
	close    sync.Once
	closeErr error
	ready    chan acceptResult
	done     chan struct{}
}

func (l *requiredListener) Accept() (net.Conn, error) {
	l.start.Do(func() { go l.acceptConnections() })
	select {
	case <-l.done:
		return nil, net.ErrClosed
	case result, ok := <-l.ready:
		if !ok {
			return nil, net.ErrClosed
		}
		return result.conn, result.err
	}
}

func (l *requiredListener) Close() error {
	l.close.Do(func() {
		close(l.done)
		l.closeErr = l.Listener.Close()
	})
	return l.closeErr
}

func (l *requiredListener) acceptConnections() {
	slots := make(chan struct{}, maxHeaderReaders)
	var readers sync.WaitGroup
	defer close(l.ready)
	defer readers.Wait()
	for {
		select {
		case <-l.done:
			return
		case slots <- struct{}{}:
		}
		conn, err := l.Listener.Accept()
		if err != nil {
			<-slots
			temporary, ok := err.(net.Error)
			if !ok || !temporary.Temporary() {
				readers.Wait()
				l.publish(acceptResult{err: err})
				return
			}
			l.publish(acceptResult{err: err})
			continue
		}
		readers.Add(1)
		go func(conn net.Conn) {
			defer readers.Done()
			defer func() { <-slots }()
			// Validate before exposing the connection, without consuming application data.
			if _, err := conn.Read(nil); err != nil {
				conn.Close()
				return
			}
			l.publish(acceptResult{conn: conn})
		}(conn)
	}
}

func (l *requiredListener) publish(result acceptResult) {
	select {
	case l.ready <- result:
	case <-l.done:
		if result.conn != nil {
			result.conn.Close()
		}
	}
}
