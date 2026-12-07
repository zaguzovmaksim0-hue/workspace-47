package main

import (
	"context"
	"errors"
	"net"
	"runtime"
	"sync/atomic"
	"testing"
	"time"

	"github.com/zaguzovmaksim0-hue/workspace-47/ws024-relay/internal/relay"
)

// Saturate every pre-auth slot; cancellation and an audit error during drain
// must not strand workers or erase the audit error.
func TestServeSaturatedAuditDrain(t *testing.T) {
	baseline := runtime.NumGoroutine()
	for round := 0; round < 8; round++ {
		listener := &countingListener{}
		ctx, cancel := context.WithCancel(context.Background())
		var entered, exited atomic.Int32
		full := make(chan struct{})
		server := serveConnectionFunc(func(ctx context.Context, conn net.Conn) error {
			defer conn.Close()
			defer exited.Add(1)
			n := entered.Add(1)
			if n == maxActiveConnections {
				close(full)
			}
			<-ctx.Done()
			if n == 1 {
				return errors.Join(ctx.Err(), relay.ErrServerAudit)
			}
			return ctx.Err()
		})
		done := make(chan error, 1)
		go func() { done <- serve(ctx, listener, server, defaultMaxSessionDuration) }()
		select {
		case <-full:
		case <-time.After(3 * time.Second):
			cancel()
			t.Fatal("pre-auth capacity was not reached")
		}
		if listener.accepts.Load() != maxActiveConnections {
			cancel()
			t.Fatal("pre-auth capacity was exceeded before shutdown")
		}
		cancel()
		select {
		case err := <-done:
			if !errors.Is(err, relay.ErrServerAudit) {
				t.Fatalf("round %d: audit error lost: %v", round, err)
			}
		case <-time.After(3 * time.Second):
			t.Fatal("saturated shutdown did not finish")
		}
		if exited.Load() != maxActiveConnections || entered.Load() != maxActiveConnections {
			t.Fatal("workers did not drain or capacity was exceeded")
		}
	}
	deadline := time.Now().Add(time.Second)
	for runtime.NumGoroutine() > baseline+2 && time.Now().Before(deadline) {
		time.Sleep(time.Millisecond)
	}
	if runtime.NumGoroutine() > baseline+2 {
		t.Fatal("goroutines did not drain")
	}
}
