package brokerproto

import (
	"encoding/binary"
	"encoding/json"
	"errors"
	"io"
	"net"
	"testing"
	"time"
)

type testPeer struct {
	net.Conn
	verified bool
}

func (p testPeer) VerifyPeer() error {
	if !p.verified {
		return ErrPeer
	}
	return nil
}

type testSession struct {
	starts, stops int
	profile       string
}

func (s *testSession) Start(profile string) bool { s.starts++; s.profile = profile; return true }
func (s *testSession) Status() State {
	if s.starts > 0 && s.stops == 0 {
		return Ready
	}
	return Disconnected
}
func (s *testSession) Stop() { s.stops++ }

func harness(t *testing.T, verified bool) (net.Conn, *testSession, <-chan error) {
	t.Helper()
	c, p := net.Pipe()
	t.Cleanup(func() { c.Close() })
	c.SetDeadline(time.Now().Add(3 * time.Second))
	s := new(testSession)
	done := make(chan error, 1)
	go func() { done <- Serve(testPeer{p, verified}, s) }()
	return c, s, done
}

func request(t *testing.T, conn net.Conn, raw string) Reply {
	t.Helper()
	if err := writeFrame(conn, []byte(raw)); err != nil {
		t.Fatal(err)
	}
	rawReply, err := readFrame(conn)
	if err != nil {
		t.Fatal(err)
	}
	var reply Reply
	if err := json.Unmarshal(rawReply, &reply); err != nil {
		t.Fatal(err)
	}
	return reply
}
func TestRejectUnverifiedPeer(t *testing.T) {
	_, s, done := harness(t, false)
	if err := <-done; !errors.Is(err, ErrPeer) || s.starts != 0 || s.stops != 0 {
		t.Fatalf("unverified peer touched backend: %+v %v", s, err)
	}
}
func TestConnectionIsSingleUseAndEOFStops(t *testing.T) {
	c, s, done := harness(t, true)
	if r := request(t, c, `{"op":"start","profile":"fixture-secret"}`); r.State != Ready || r.Error != "" {
		t.Fatalf("%+v", r)
	}
	if r := request(t, c, `{"op":"start","profile":"other"}`); r.Error != "already_requested" {
		t.Fatalf("%+v", r)
	}
	if r := request(t, c, `{"op":"state"}`); r.State != Ready {
		t.Fatalf("%+v", r)
	}
	c.Close()
	if err := <-done; err != nil || s.starts != 1 || s.stops != 1 || s.profile != "fixture-secret" {
		t.Fatalf("%+v %v", s, err)
	}
}
func TestMalformedFrameClosesOwnedSession(t *testing.T) {
	for _, raw := range []string{
		`{"op":"unknown"}`, `{"op":"state","profile":"secret"}`, `{"op":"start","profile":""}`,
		`{"op":"state","op":"start"}`, `{"op":"state","OP":"stop"}`,
		`{"op":"state"}{}`, `{"op":null}`, `{"op":"state","path":"C:/Windows"}`,
	} {
		t.Run(raw, func(t *testing.T) {
			c, s, done := harness(t, true)
			request(t, c, `{"op":"start","profile":"fixture"}`)
			if err := writeFrame(c, []byte(raw)); err != nil {
				t.Fatal(err)
			}
			if err := <-done; !errors.Is(err, ErrFrame) || s.starts != 1 || s.stops != 1 {
				t.Fatalf("%+v %v", s, err)
			}
		})
	}
}
func TestFrameBoundAndTruncation(t *testing.T) {
	for _, n := range []uint32{0, MaxFrame + 1, 10} {
		c, s, done := harness(t, true)
		var head [4]byte
		binary.BigEndian.PutUint32(head[:], n)
		if _, err := c.Write(head[:]); err != nil {
			t.Fatal(err)
		}
		if n == 10 {
			c.Write([]byte("xx"))
			c.Close()
		}
		if err := <-done; (!errors.Is(err, ErrFrame) && !errors.Is(err, io.ErrUnexpectedEOF)) || s.starts != 0 || s.stops != 1 {
			t.Fatalf("%+v %v", s, err)
		}
	}
}
func TestExplicitStopClosesChannel(t *testing.T) {
	c, s, done := harness(t, true)
	if r := request(t, c, `{"op":"stop"}`); r.State != Disconnected {
		t.Fatalf("%+v", r)
	}
	if err := <-done; err != nil || s.stops == 0 {
		t.Fatalf("%+v %v", s, err)
	}
}
