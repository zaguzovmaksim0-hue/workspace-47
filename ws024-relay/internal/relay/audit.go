package relay

import (
	"encoding/json"
	"errors"
	"io"
	"reflect"
	"sync"
	"time"
)

var (
	errInvalidAuditRecord = errors.New("invalid audit record")
	errInvalidAuditWriter = errors.New("invalid audit writer")
	errAuditWrite         = errors.New("audit write failed")
)

// AuditResultCode is a closed set of non-sensitive relay outcomes. Values are
// validated before a record can be created or serialized.
type AuditResultCode uint8

const (
	AuditResultSuccess AuditResultCode = iota + 1
	AuditResultProtocolRejected
	AuditResultCredentialRejected
	AuditResultAdmissionRejected
	AuditResultUpstreamUnavailable
	AuditResultPumpIdleTimeout
	AuditResultPumpSessionLimit
	AuditResultPumpByteLimit
	AuditResultPumpIOFailure
	AuditResultInternalFailure
)

type auditDurationBucket uint8

const (
	auditDurationLessThanOneSecond auditDurationBucket = iota + 1
	auditDurationOneToTenSeconds
	auditDurationTenToThirtySeconds
	auditDurationThirtyToSixtySeconds
	auditDurationAtLeastSixtySeconds
)

type auditByteBucket uint8

const (
	auditBytesZero auditByteBucket = iota + 1
	auditBytesOneToFourKiB
	auditBytesFourToSixtyFourKiB
	auditBytesSixtyFourKiBToOneMiB
	auditBytesOneToFourMiB
)

// AuditRecord is immutable outside this package. It stores only closed enums
// and buckets; exact duration, exact byte counts, peers, credentials, payload,
// authority input, certificates, and request identifiers are discarded by the
// constructor.
type AuditRecord struct {
	protocolVersion  string
	result           AuditResultCode
	duration         auditDurationBucket
	downstreamBucket auditByteBucket
	upstreamBucket   auditByteBucket
}

// NewAuditRecord immediately reduces exact in-memory measurements to coarse
// buckets. The returned record cannot be mutated into an arbitrary log entry.
func NewAuditRecord(
	result AuditResultCode,
	duration time.Duration,
	pump PumpResult,
) (AuditRecord, error) {
	if !validAuditResult(result) || duration < 0 ||
		pump.DownstreamToUpstreamBytes < 0 ||
		pump.DownstreamToUpstreamBytes > maxPumpBytesPerDirection ||
		pump.UpstreamToDownstreamBytes < 0 ||
		pump.UpstreamToDownstreamBytes > maxPumpBytesPerDirection {
		return AuditRecord{}, errInvalidAuditRecord
	}
	return AuditRecord{
		protocolVersion:  TunnelProtocolVersion,
		result:           result,
		duration:         durationBucket(duration),
		downstreamBucket: byteBucket(pump.DownstreamToUpstreamBytes),
		upstreamBucket:   byteBucket(pump.UpstreamToDownstreamBytes),
	}, nil
}

// MarshalJSON emits exactly five fixed fields. No caller-provided string is
// accepted anywhere in AuditRecord.
func (record AuditRecord) MarshalJSON() ([]byte, error) {
	if !record.valid() {
		return nil, errInvalidAuditRecord
	}
	return json.Marshal(struct {
		ProtocolVersion            string `json:"protocol_version"`
		Result                     string `json:"result"`
		DurationBucket             string `json:"duration_bucket"`
		DownstreamToUpstreamBucket string `json:"downstream_to_upstream_bucket"`
		UpstreamToDownstreamBucket string `json:"upstream_to_downstream_bucket"`
	}{
		ProtocolVersion:            TunnelProtocolVersion,
		Result:                     auditResultName(record.result),
		DurationBucket:             durationBucketName(record.duration),
		DownstreamToUpstreamBucket: byteBucketName(record.downstreamBucket),
		UpstreamToDownstreamBucket: byteBucketName(record.upstreamBucket),
	})
}

func (record AuditRecord) valid() bool {
	return record.protocolVersion == TunnelProtocolVersion &&
		validAuditResult(record.result) &&
		validDurationBucket(record.duration) &&
		validByteBucket(record.downstreamBucket) &&
		validByteBucket(record.upstreamBucket)
}

const auditWriteTimeout = 2 * time.Second

// SafeAudit serializes complete JSON lines and fails closed on a stalled sink.
// A sink implementing SetWriteDeadline(time.Time) error should honor the
// absolute deadline for pending and future writes. An io.Closer sink must
// support concurrent Close and Write, with prompt Close interrupting writes.
// SafeAudit owns the sink on failure and may close it permanently. Arbitrary
// plain io.Writer sinks cannot be interrupted; at most one worker remains stuck.
// A nonconforming Closer may also strand the single cancellation goroutine,
// but cannot keep Record callers waiting or permit another write.
type SafeAudit struct {
	writer   io.Writer
	gate     chan struct{}
	failed   chan struct{}
	failOnce sync.Once
	timeout  time.Duration
}

func NewSafeAudit(writer io.Writer) (*SafeAudit, error) {
	if nilInterface(writer) {
		return nil, errInvalidAuditWriter
	}
	return &SafeAudit{
		writer: writer, gate: make(chan struct{}, 1),
		failed: make(chan struct{}), timeout: auditWriteTimeout,
	}, nil
}

func (audit *SafeAudit) fail() error {
	audit.failOnce.Do(func() { close(audit.failed) })
	return errAuditWrite
}

// interrupt is called only by the owner of the in-flight write, after the
// failure latch is closed. Deadline-capable writers already have a deadline;
// Close also handles sinks that do not support write deadlines (e.g. pipes).
func (audit *SafeAudit) interrupt() {
	if closer, ok := audit.writer.(io.Closer); ok {
		// Do not let a broken Close implementation hold the audit gate.
		go func() { _ = closer.Close() }()
	}
}

func (audit *SafeAudit) Record(record AuditRecord) error {
	if audit == nil || nilInterface(audit.writer) || audit.gate == nil {
		return errInvalidAuditWriter
	}
	encoded, err := record.MarshalJSON()
	if err != nil {
		return err
	}
	encoded = append(encoded, '\n')
	deadline := time.Now().Add(audit.timeout)
	timer := time.NewTimer(time.Until(deadline))
	defer stopTimer(timer)
	select {
	case <-audit.failed:
		clear(encoded)
		return errAuditWrite
	case <-timer.C:
		clear(encoded)
		return audit.fail()
	case audit.gate <- struct{}{}:
	}
	defer func() { <-audit.gate }()
	select {
	case <-audit.failed:
		clear(encoded)
		return errAuditWrite
	default:
	}
	done := make(chan error, 1)
	go func() {
		var writeErr error
		defer func() {
			clear(encoded)
			done <- writeErr
		}()
		if sink, ok := audit.writer.(interface{ SetWriteDeadline(time.Time) error }); ok {
			// Some io.Closer implementations (notably regular files) expose
			// this method but do not support deadlines. Close is the fallback.
			if err := sink.SetWriteDeadline(deadline); err != nil {
				if _, ok := audit.writer.(io.Closer); !ok {
					writeErr = err
					return
				}
			}
		}
		select {
		case <-audit.failed:
			writeErr = errAuditWrite
			return
		default:
		}
		_, writeErr = writeAll(audit.writer, encoded)
	}()
	select {
	case <-timer.C:
		err := audit.fail()
		audit.interrupt()
		return err
	case <-audit.failed:
		audit.interrupt()
		return errAuditWrite
	case writeErr := <-done:
		if writeErr != nil {
			return audit.fail()
		}
		select {
		case <-audit.failed:
			return errAuditWrite
		default:
			return nil
		}
	}
}

func nilInterface(value any) bool {
	if value == nil {
		return true
	}
	reflected := reflect.ValueOf(value)
	switch reflected.Kind() {
	case reflect.Chan, reflect.Func, reflect.Interface, reflect.Map, reflect.Ptr, reflect.Slice:
		return reflected.IsNil()
	default:
		return false
	}
}

func validAuditResult(result AuditResultCode) bool {
	switch result {
	case AuditResultSuccess,
		AuditResultProtocolRejected,
		AuditResultCredentialRejected,
		AuditResultAdmissionRejected,
		AuditResultUpstreamUnavailable,
		AuditResultPumpIdleTimeout,
		AuditResultPumpSessionLimit,
		AuditResultPumpByteLimit,
		AuditResultPumpIOFailure,
		AuditResultInternalFailure:
		return true
	default:
		return false
	}
}

func auditResultName(result AuditResultCode) string {
	switch result {
	case AuditResultSuccess:
		return "success"
	case AuditResultProtocolRejected:
		return "protocol_rejected"
	case AuditResultCredentialRejected:
		return "credential_rejected"
	case AuditResultAdmissionRejected:
		return "admission_rejected"
	case AuditResultUpstreamUnavailable:
		return "upstream_unavailable"
	case AuditResultPumpIdleTimeout:
		return "pump_idle_timeout"
	case AuditResultPumpSessionLimit:
		return "pump_session_limit"
	case AuditResultPumpByteLimit:
		return "pump_byte_limit"
	case AuditResultPumpIOFailure:
		return "pump_io_failure"
	case AuditResultInternalFailure:
		return "internal_failure"
	default:
		return ""
	}
}

func durationBucket(duration time.Duration) auditDurationBucket {
	switch {
	case duration < time.Second:
		return auditDurationLessThanOneSecond
	case duration < 10*time.Second:
		return auditDurationOneToTenSeconds
	case duration < 30*time.Second:
		return auditDurationTenToThirtySeconds
	case duration < 60*time.Second:
		return auditDurationThirtyToSixtySeconds
	default:
		return auditDurationAtLeastSixtySeconds
	}
}

func validDurationBucket(bucket auditDurationBucket) bool {
	return bucket >= auditDurationLessThanOneSecond && bucket <= auditDurationAtLeastSixtySeconds
}

func durationBucketName(bucket auditDurationBucket) string {
	switch bucket {
	case auditDurationLessThanOneSecond:
		return "lt_1s"
	case auditDurationOneToTenSeconds:
		return "1_10s"
	case auditDurationTenToThirtySeconds:
		return "10_30s"
	case auditDurationThirtyToSixtySeconds:
		return "30_60s"
	case auditDurationAtLeastSixtySeconds:
		return "ge_60s"
	default:
		return ""
	}
}

func byteBucket(count int64) auditByteBucket {
	switch {
	case count == 0:
		return auditBytesZero
	case count <= 4*1024:
		return auditBytesOneToFourKiB
	case count <= 64*1024:
		return auditBytesFourToSixtyFourKiB
	case count <= 1024*1024:
		return auditBytesSixtyFourKiBToOneMiB
	default:
		return auditBytesOneToFourMiB
	}
}

func validByteBucket(bucket auditByteBucket) bool {
	return bucket >= auditBytesZero && bucket <= auditBytesOneToFourMiB
}

func byteBucketName(bucket auditByteBucket) string {
	switch bucket {
	case auditBytesZero:
		return "zero"
	case auditBytesOneToFourKiB:
		return "1_4kib"
	case auditBytesFourToSixtyFourKiB:
		return "4_64kib"
	case auditBytesSixtyFourKiBToOneMiB:
		return "64kib_1mib"
	case auditBytesOneToFourMiB:
		return "1_4mib"
	default:
		return ""
	}
}
