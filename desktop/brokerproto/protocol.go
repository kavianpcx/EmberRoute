// Package brokerproto is transport-independent framing for a future owner-only
// Windows broker. It never opens a listener or launches an elevated process.
package brokerproto

import (
	"bytes"
	"encoding/binary"
	"encoding/json"
	"errors"
	"io"
	"time"
)

const MaxFrame = 64 * 1024
const IOTimeout = 30 * time.Second

var (
	ErrPeer  = errors.New("broker peer not authenticated")
	ErrFrame = errors.New("invalid broker frame")
)

// VerifiedTransport owns a single native peer. VerifyPeer is an integration
// requirement: check Windows peer PID, session, token SID, and the expected
// process handle before reading any user input. Do not adapt arbitrary sockets.
type VerifiedTransport interface {
	io.ReadWriteCloser
	VerifyPeer() error
	SetReadDeadline(time.Time) error
	SetWriteDeadline(time.Time) error
}

// Session returns status codes only. No raw backend errors, tokens, config,
// paths or endpoints cross the privilege boundary in a reply.
type Session interface {
	Start(profile string) bool
	Status() State
	Stop()
}

type State string

const (
	Disconnected State = "disconnected"
	Connecting   State = "connecting"
	Ready        State = "ready"
	Stopping     State = "stopping"
	Failed       State = "error"
)

type Request struct {
	Op      string `json:"op"`
	Profile string `json:"profile,omitempty"`
}
type Reply struct {
	State State  `json:"state"`
	Error string `json:"error,omitempty"`
}

// Serve accepts at most one Connect for the lifetime of an authenticated pipe.
// Its owner must maintain the pipe. EOF, malformed frames and deadlines are
// fail-closed: the owned session stops before Serve returns.
func Serve(peer VerifiedTransport, session Session) error {
	defer peer.Close()
	if err := peer.VerifyPeer(); err != nil {
		return ErrPeer
	}
	stopped := false
	stop := func() {
		if !stopped {
			stopped = true
			session.Stop()
		}
	}
	defer stop()
	started := false
	for {
		if err := peer.SetReadDeadline(time.Now().Add(IOTimeout)); err != nil {
			if errors.Is(err, io.ErrClosedPipe) {
				return nil
			}
			return err
		}
		frame, err := readFrame(peer)
		if errors.Is(err, io.EOF) {
			return nil
		}
		if err != nil {
			return err
		}
		req, err := parse(frame)
		clear(frame)
		if err != nil {
			return err
		}
		reply := Reply{}
		switch req.Op {
		case "start":
			if started {
				reply.Error = "already_requested"
			} else {
				started = true
				if !session.Start(req.Profile) {
					reply.Error = "start_rejected"
				}
			}
		case "state":
		case "stop":
			stop()
		}
		reply.State = session.Status()
		switch reply.State {
		case Disconnected, Connecting, Ready, Stopping, Failed:
		default:
			reply.State = Failed
		}
		data, _ := json.Marshal(reply)
		if err := peer.SetWriteDeadline(time.Now().Add(IOTimeout)); err != nil {
			return err
		}
		if err := writeFrame(peer, data); err != nil {
			return err
		}
		if req.Op == "stop" {
			return nil
		}
	}
}

func parse(frame []byte) (Request, error) {
	var req Request
	d := json.NewDecoder(bytes.NewReader(frame))
	start, err := d.Token()
	if err != nil || start != json.Delim('{') {
		return req, ErrFrame
	}
	seen := map[string]bool{}
	for d.More() {
		k, err := d.Token()
		if err != nil {
			return req, ErrFrame
		}
		key, ok := k.(string)
		if !ok || seen[key] {
			return req, ErrFrame
		}
		seen[key] = true
		var value any
		if err := d.Decode(&value); err != nil {
			return req, ErrFrame
		}
		s, ok := value.(string)
		if !ok {
			return req, ErrFrame
		}
		switch key {
		case "op":
			req.Op = s
		case "profile":
			req.Profile = s
		default:
			return req, ErrFrame
		}
	}
	end, err := d.Token()
	if err != nil || end != json.Delim('}') {
		return req, ErrFrame
	}
	if _, err = d.Token(); !errors.Is(err, io.EOF) {
		return req, ErrFrame
	}
	switch req.Op {
	case "start":
		if req.Profile == "" {
			return req, ErrFrame
		}
	case "state", "stop":
		if seen["profile"] {
			return req, ErrFrame
		}
	default:
		return req, ErrFrame
	}
	return req, nil
}

func readFrame(r io.Reader) ([]byte, error) {
	var h [4]byte
	if _, err := io.ReadFull(r, h[:]); err != nil {
		return nil, err
	}
	n := binary.BigEndian.Uint32(h[:])
	if n == 0 || n > MaxFrame {
		return nil, ErrFrame
	}
	frame := make([]byte, n)
	if _, err := io.ReadFull(r, frame); err != nil {
		clear(frame)
		if errors.Is(err, io.EOF) {
			err = io.ErrUnexpectedEOF
		}
		return nil, err
	}
	return frame, nil
}

func writeFrame(w io.Writer, data []byte) error {
	var h [4]byte
	binary.BigEndian.PutUint32(h[:], uint32(len(data)))
	for _, p := range [][]byte{h[:], data} {
		n, err := w.Write(p)
		if err != nil {
			return err
		}
		if n != len(p) {
			return io.ErrShortWrite
		}
	}
	return nil
}
