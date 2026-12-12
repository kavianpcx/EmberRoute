//go:build windows

package main

import (
	"context"
	"testing"
	"time"

	box "github.com/sagernet/sing-box"
	"github.com/sagernet/sing-box/option"
	sbjson "github.com/sagernet/sing/common/json"
)

const fixtureVLESS = `{"type":"vless","server":"127.0.0.1","server_port":443,"uuid":"11111111-2222-4333-8444-555555555555"}`

func TestWindowsRefusesWithoutElevation(t *testing.T) {
	backend := &windowsTunnel{phase: "disconnected"}
	state, err := backend.start(fixtureVLESS)
	if err == nil || state["needsElevation"] != true || state["state"] != "disconnected" || backend.current != nil {
		t.Fatalf("non-elevated guard failed: %v, %v", state, err)
	}
}

func TestWindowsPinnedCoreSchema(t *testing.T) {
	encoded, err := managedTunnelConfig(fixtureVLESS, "EmberRoute-aabbcc112233")
	if err != nil {
		t.Fatal(err)
	}
	ctx := managedCoreContext(context.Background())
	opts, err := sbjson.UnmarshalExtendedContext[option.Options](ctx, encoded)
	if err != nil {
		t.Fatal(err)
	}
	core, err := box.New(box.Options{Context: ctx, Options: opts})
	if err != nil {
		t.Fatal(err)
	}
	// Never call Start here: the exact production policy owns default routes.
	if err := core.Close(); err != nil {
		t.Fatal(err)
	}
}

func TestWindowsCancellationWaitsForSessionCleanup(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	session := &windowsTunnelSession{adapter: "EmberRoute-aabbcc112233", cancel: cancel, done: make(chan struct{})}
	backend := &windowsTunnel{current: session, phase: "connecting", elevated: true}
	go func() {
		<-ctx.Done()
		backend.run(ctx, session, []byte("not reached by cancelled session"))
	}()
	done := make(chan struct{})
	go func() { backend.stop(); close(done) }()
	select {
	case <-done:
	case <-time.After(2 * time.Second):
		t.Fatal("shutdown did not finish")
	}
	if state := backend.state(); state["state"] != "disconnected" || state["adapter"] != nil {
		t.Fatalf("unexpected state after cleanup: %v", state)
	}
}
