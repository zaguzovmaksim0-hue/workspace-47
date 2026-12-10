package main

import (
	"context"
	"errors"
	"math/rand"
	"net"
	"sync"
	"sync/atomic"
	"testing"
	"testing/synctest"

	"github.com/zaguzovmaksim0-hue/workspace-47/ws024-relay/internal/relay"
)

// net.Listener permits Accept to unblock before Close has finished.
type drainListener struct {
	accepting chan struct{}
	acceptErr chan struct{}
	closing   chan struct{}
	finish    chan struct{}
	once      sync.Once
	calls     atomic.Int32
	sessions  int
}

func (l *drainListener) Accept() (net.Conn, error) {
	if l.sessions > 0 {
		n := l.sessions
		l.sessions--
		return &blockingConn{remote: &net.TCPAddr{
			IP:   net.IPv4(198, 51, 100, byte(n)),
			Port: 10000 + n,
		}}, nil
	}
	close(l.accepting)
	select {
	case <-l.acceptErr:
	case <-l.closing:
	}
	return nil, net.ErrClosed
}
func (l *drainListener) Addr() net.Addr { return &net.TCPAddr{} }
func (l *drainListener) Close() error {
	l.calls.Add(1)
	l.once.Do(func() { close(l.closing) })
	<-l.finish
	return nil
}

func checkJoinedClose(t *testing.T, sessions, stop int) {
	t.Helper()
	synctest.Test(t, func(t *testing.T) {
		l := &drainListener{accepting: make(chan struct{}), acceptErr: make(chan struct{}), closing: make(chan struct{}), finish: make(chan struct{}), sessions: sessions}
		ctx, cancel := context.WithCancel(context.Background())
		defer cancel()
		var started, ended atomic.Int32
		report := make(chan struct{})
		server := serveConnectionFunc(func(ctx context.Context, c net.Conn) error {
			defer c.Close()
			defer ended.Add(1)
			if started.Add(1) == 1 && stop == 2 {
				<-report
				return relay.ErrServerAudit
			}
			<-ctx.Done()
			return ctx.Err()
		})
		done := make(chan error, 1)
		go func() { done <- serve(ctx, l, server, defaultMaxSessionDuration) }()
		<-l.accepting
		var want error
		switch stop {
		case 0:
			cancel()
		case 1:
			close(l.acceptErr)
			want = errServe
		case 2:
			close(report)
			want = relay.ErrServerAudit
		}
		<-l.closing
		synctest.Wait()
		select {
		case <-done:
			close(l.finish)
			t.Fatal("serve returned before listener.Close completed")
		default:
		}
		close(l.finish)
		if err := <-done; !errors.Is(err, want) {
			t.Fatalf("serve returned %v, want %v", err, want)
		}
		if l.calls.Load() != 1 || ended.Load() != int32(sessions) {
			t.Fatalf("close calls=%d drained=%d/%d", l.calls.Load(), ended.Load(), sessions)
		}
	})
}
func TestShutdownJoinsListenerClose(t *testing.T) {
	checkJoinedClose(t, 1, 0)
}
func TestSeededShutdownDrainsAcceptedSessionsAndListener(t *testing.T) {
	rng := rand.New(rand.NewSource(10005))
	for range 32 {
		n, stop := 1+rng.Intn(8), rng.Intn(3)
		t.Run("", func(t *testing.T) { checkJoinedClose(t, n, stop) })
	}
}
