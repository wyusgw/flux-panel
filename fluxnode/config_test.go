package main

import "testing"

func TestPanelOrigin(t *testing.T) {
	for address, want := range map[string]string{
		"panel.test:6365":    "http://panel.test:6365",
		"ws://panel.test":    "http://panel.test",
		"wss://[::1]:8443/":  "https://[::1]:8443",
		"https://panel.test": "https://panel.test",
	} {
		got, err := panelOrigin(address)
		if err != nil || got.String() != want {
			t.Errorf("%s: got %v, %v", address, got, err)
		}
	}
	for _, address := range []string{"ftp://panel.test", "https://panel.test/private", "wss://", "https://user@panel.test"} {
		if _, err := panelOrigin(address); err == nil {
			t.Errorf("accepted %q", address)
		}
	}
}
