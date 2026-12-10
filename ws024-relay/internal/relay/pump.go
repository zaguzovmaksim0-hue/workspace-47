package relay

import (
	"context"
	"errors"
	"io"
	"net"
	"sync"
	"sync/atomic"
	"time"
)

// MaxSessionDuration caps the entire accepted connection lifetime.
const MaxSessionDuration = 90 * time.Second

const (
	maxPumpIdleTimeout          = 30 * time.Second
	maxPumpSessionDuration      = MaxSessionDuration
	maxPumpBytesPerDirection    = 4 * 1024 * 1024
	defaultPumpDirectionBufSize = 32 * 1024
	maxConsecutiveEmptyReads    = 100
)

var (
	errInvalidPumpLimits   = errors.New("invalid pump parameters")
	errPumpIdleTimeout     = errors.New("pump idle timeout")
	errPumpSessionDuration = errors.New("pump session duration exceeded")
	errPumpByteLimit       = errors.New("pump byte limit exceeded")
	errPumpIO              = errors.New("pump I/O failed")
)

// PumpLimits bounds one opaque nested-TLS session. Values may be lower than
// the design maxima for tests or conservative deployment configuration, but
// they can never raise those maxima.
type PumpLimits struct {
	IdleTimeout          time.Duration
	MaxSessionDuration   time.Duration
	MaxBytesPerDirection int64
}

// PumpResult contains exact in-memory counters for later conversion to coarse
// audit buckets. It never contains payload, peer, authority, credential, or a
// request identifier.
type PumpResult struct {
	DownstreamToUpstreamBytes int64
	UpstreamToDownstreamBytes int64
}

// Pump copies the opaque inner-TLS stream in both directions. downstreamReader
// must be the reader that parsed CONNECT so bytes already buffered after the
// header are forwarded before additional reads from downstream.
func Pump(
	ctx context.Context,
	downstream net.Conn,
	downstreamReader io.Reader,
	upstream net.Conn,
	limits PumpLimits,
) (PumpResult, error) {
	return pumpWithBufferFactory(
		ctx,
		downstream,
		downstreamReader,
		upstream,
		limits,
		func() []byte { return make([]byte, defaultPumpDirectionBufSize) },
	)
}

type pumpDirection uint8

const (
	pumpDownstreamToUpstream pumpDirection = iota
	pumpUpstreamToDownstream
)

type pumpDirectionResult struct {
	direction pumpDirection
	bytes     int64
	err       error
}

type closeWriter interface {
	CloseWrite() error
}

type pumpTimer interface {
	C() <-chan time.Time
	Reset(time.Duration) bool
	Stop() bool
}

type realPumpTimer struct {
	timer *time.Timer
}

func (t *realPumpTimer) C() <-chan time.Time        { return t.timer.C }
func (t *realPumpTimer) Reset(d time.Duration) bool { return t.timer.Reset(d) }
func (t *realPumpTimer) Stop() bool                 { return t.timer.Stop() }

type pumpClock struct {
	now      func() time.Time
	newTimer func(time.Duration) pumpTimer
}

func defaultPumpClock() pumpClock {
	return pumpClock{
		now: time.Now,
		newTimer: func(d time.Duration) pumpTimer {
			return &realPumpTimer{timer: time.NewTimer(d)}
		},
	}
}

func pumpWithBufferFactory(
	ctx context.Context,
	downstream net.Conn,
	downstreamReader io.Reader,
	upstream net.Conn,
	limits PumpLimits,
	bufferFactory func() []byte,
) (PumpResult, error) {
	return pumpWithClock(
		ctx,
		downstream,
		downstreamReader,
		upstream,
		limits,
		bufferFactory,
		defaultPumpClock(),
	)
}

func pumpWithClock(
	ctx context.Context,
	downstream net.Conn,
	downstreamReader io.Reader,
	upstream net.Conn,
	limits PumpLimits,
	bufferFactory func() []byte,
	clock pumpClock,
) (PumpResult, error) {
	if !validPumpParameters(ctx, downstream, downstreamReader, upstream, limits, bufferFactory) ||
		clock.now == nil || clock.newTimer == nil {
		return PumpResult{}, errInvalidPumpLimits
	}

	downstreamBuffer := bufferFactory()
	upstreamBuffer := bufferFactory()
	if len(downstreamBuffer) == 0 || len(upstreamBuffer) == 0 {
		clear(downstreamBuffer)
		clear(upstreamBuffer)
		return PumpResult{}, errInvalidPumpLimits
	}
	defer clear(downstreamBuffer)
	defer clear(upstreamBuffer)

	var closeOnce sync.Once
	closeBoth := func() {
		closeOnce.Do(func() {
			_ = downstream.Close()
			_ = upstream.Close()
		})
	}

	started := clock.now()
	sessionDeadline := started.Add(limits.MaxSessionDuration)
	useSessionTimer := true
	if deadline, ok := ctx.Deadline(); ok && !deadline.After(sessionDeadline) {
		sessionDeadline = deadline
		useSessionTimer = false
	}
	if err := normalizePumpOutcome(ctx, started, sessionDeadline, nil); err != nil {
		closeBoth()
		return PumpResult{}, err
	}

	// Track the latest successful write as a monotonic offset from started so
	// idle expiry is rechecked against actual progress and never relies on
	// timer-consumer scheduling.
	var lastWriteNanos atomic.Int64
	recordWrite := func() {
		elapsed := int64(clock.now().Sub(started))
		for {
			prev := lastWriteNanos.Load()
			if elapsed <= prev {
				return
			}
			if lastWriteNanos.CompareAndSwap(prev, elapsed) {
				return
			}
		}
	}

	results := make(chan pumpDirectionResult, 2)
	var workers sync.WaitGroup
	workers.Add(2)

	go func() {
		defer workers.Done()
		n, err := copyPumpDirectionWithActivity(
			downstreamReader,
			upstream,
			limits.MaxBytesPerDirection,
			recordWrite,
			downstreamBuffer,
		)
		if err == nil {
			err = halfCloseDestination(upstream)
		}
		results <- pumpDirectionResult{
			direction: pumpDownstreamToUpstream,
			bytes:     n,
			err:       err,
		}
	}()
	go func() {
		defer workers.Done()
		n, err := copyPumpDirectionWithActivity(
			upstream,
			downstream,
			limits.MaxBytesPerDirection,
			recordWrite,
			upstreamBuffer,
		)
		if err == nil {
			err = halfCloseDestination(downstream)
		}
		results <- pumpDirectionResult{
			direction: pumpUpstreamToDownstream,
			bytes:     n,
			err:       err,
		}
	}()

	armNow := clock.now()
	initialIdleWait := earlierDeadline(started.Add(limits.IdleTimeout), sessionDeadline).Sub(armNow)
	if initialIdleWait < 0 {
		initialIdleWait = 0
	}
	idleTimer := clock.newTimer(initialIdleWait)
	defer stopPumpTimer(idleTimer)

	// An earlier accepted-session deadline is already running in the context.
	// Only standalone callers (or stricter pump limits) need a separate timer.
	var sessionDone <-chan time.Time
	if useSessionTimer {
		sessionWait := sessionDeadline.Sub(armNow)
		if sessionWait < 0 {
			sessionWait = 0
		}
		sessionTimer := clock.newTimer(sessionWait)
		defer stopPumpTimer(sessionTimer)
		sessionDone = sessionTimer.C()
	}

	var result PumpResult
	var terminalErr error
	completed := 0
	ctxDone := ctx.Done()
	idleDone := idleTimer.C()
	terminate := func(err error) {
		if terminalErr != nil {
			return
		}
		terminalErr = err
		ctxDone = nil
		idleDone = nil
		sessionDone = nil
		closeBoth()
	}

	for completed < 2 {
		select {
		case directionResult := <-results:
			completed++
			switch directionResult.direction {
			case pumpDownstreamToUpstream:
				result.DownstreamToUpstreamBytes = directionResult.bytes
			case pumpUpstreamToDownstream:
				result.UpstreamToDownstreamBytes = directionResult.bytes
			}

			if directionResult.err != nil {
				if terminalErr == nil {
					if errors.Is(directionResult.err, errPumpByteLimit) {
						terminate(errPumpByteLimit)
					} else {
						terminate(errPumpIO)
					}
				}
				continue
			}

		case <-idleDone:
			now := clock.now()
			if !now.Before(sessionDeadline) {
				terminate(errPumpSessionDuration)
				continue
			}
			lastWrite := started.Add(time.Duration(lastWriteNanos.Load()))
			idleDeadline := lastWrite.Add(limits.IdleTimeout)
			if !now.Before(idleDeadline) {
				terminate(errPumpIdleTimeout)
				continue
			}
			nextWait := earlierDeadline(idleDeadline, sessionDeadline).Sub(now)
			resetPumpTimer(idleTimer, nextWait)

		case <-sessionDone:
			terminate(errPumpSessionDuration)

		case <-ctxDone:
			terminate(normalizePumpOutcome(ctx, clock.now(), sessionDeadline, nil))
		}
	}

	workers.Wait()
	closeBoth()

	// Linearization point: once both direction workers have joined, apply
	// deterministic terminal precedence regardless of select order.
	return result, normalizePumpOutcome(ctx, clock.now(), sessionDeadline, terminalErr)
}

// normalizePumpOutcome applies deterministic terminal precedence at a single
// linearization point: session duration > context cancellation > direction or
// idle failure > clean completion. Checking ctx.Err() before context.Cause(ctx)
// ensures a concurrent errPumpSessionDuration cause is never downgraded.
func normalizePumpOutcome(ctx context.Context, now, sessionDeadline time.Time, pumpErr error) error {
	if errors.Is(pumpErr, errPumpSessionDuration) || !now.Before(sessionDeadline) {
		return errPumpSessionDuration
	}
	if err := ctx.Err(); err != nil {
		if errors.Is(context.Cause(ctx), errPumpSessionDuration) {
			return errPumpSessionDuration
		}
		return err
	}
	return pumpErr
}

func halfCloseDestination(dst net.Conn) error {
	writer, ok := dst.(closeWriter)
	if !ok || writer.CloseWrite() != nil {
		return errPumpIO
	}
	return nil
}

func validPumpParameters(
	ctx context.Context,
	downstream net.Conn,
	downstreamReader io.Reader,
	upstream net.Conn,
	limits PumpLimits,
	bufferFactory func() []byte,
) bool {
	return ctx != nil && downstream != nil && downstreamReader != nil && upstream != nil &&
		bufferFactory != nil && validPumpLimits(limits)
}

func validPumpLimits(limits PumpLimits) bool {
	return limits.IdleTimeout > 0 && limits.IdleTimeout <= maxPumpIdleTimeout &&
		limits.MaxSessionDuration > 0 && limits.MaxSessionDuration <= maxPumpSessionDuration &&
		limits.MaxBytesPerDirection > 0 && limits.MaxBytesPerDirection <= maxPumpBytesPerDirection
}

func copyPumpDirection(
	src io.Reader,
	dst io.Writer,
	maxBytes int64,
	activity chan<- struct{},
	buffer []byte,
) (int64, error) {
	return copyPumpDirectionWithActivity(src, dst, maxBytes, func() {
		notePumpActivity(activity)
	}, buffer)
}

func copyPumpDirectionWithActivity(
	src io.Reader,
	dst io.Writer,
	maxBytes int64,
	onActivity func(),
	buffer []byte,
) (int64, error) {
	var copied int64
	emptyReads := 0

	for {
		remaining := maxBytes - copied
		readSize := len(buffer)
		if remaining < int64(readSize) {
			readSize = int(remaining) + 1
		}

		n, readErr := src.Read(buffer[:readSize])
		if n > 0 {
			emptyReads = 0
			allowed := n
			exceeded := int64(n) > remaining
			if exceeded {
				allowed = int(remaining)
			}
			if allowed > 0 {
				written, writeErr := writeAllWithActivity(dst, buffer[:allowed], onActivity)
				copied += int64(written)
				if writeErr != nil {
					clear(buffer[:n])
					return copied, errPumpIO
				}
			}
			clear(buffer[:n])
			if exceeded {
				return copied, errPumpByteLimit
			}
		} else {
			emptyReads++
		}

		if readErr == io.EOF {
			return copied, nil
		}
		if readErr != nil {
			return copied, errPumpIO
		}
		if emptyReads >= maxConsecutiveEmptyReads {
			return copied, errPumpIO
		}
	}
}

func writeAll(dst io.Writer, data []byte) (int, error) {
	return writeAllWithActivity(dst, data, nil)
}

// A successful partial write is activity even before the whole input buffer drains.
func writeAllWithActivity(dst io.Writer, data []byte, onActivity func()) (int, error) {
	written := 0
	for written < len(data) {
		n, err := dst.Write(data[written:])
		written += n
		if n > 0 && onActivity != nil {
			onActivity()
		}
		if err != nil {
			return written, err
		}
		if n == 0 {
			return written, io.ErrNoProgress
		}
	}
	return written, nil
}

func notePumpActivity(activity chan<- struct{}) {
	select {
	case activity <- struct{}{}:
	default:
	}
}

func resetPumpTimer(timer pumpTimer, duration time.Duration) {
	if !timer.Stop() {
		select {
		case <-timer.C():
		default:
		}
	}
	timer.Reset(duration)
}

func stopPumpTimer(timer pumpTimer) {
	if !timer.Stop() {
		select {
		case <-timer.C():
		default:
		}
	}
}

func stopTimer(timer *time.Timer) {
	if !timer.Stop() {
		select {
		case <-timer.C:
		default:
		}
	}
}
