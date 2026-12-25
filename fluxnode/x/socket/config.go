package socket

import (
	"os"

	"github.com/wyusgw/flux-panel/fluxnode/x/config"
)

func saveConfig() error {
	return config.OnUpdate(writeConfig)
}

func writeConfig(c *config.Config) error {
	f, err := os.CreateTemp(".", ".fluxnode-*.json")
	if err != nil {
		return err
	}
	defer os.Remove(f.Name())

	writeErr := c.Write(f, "json")
	if writeErr == nil {
		writeErr = f.Sync()
	}
	closeErr := f.Close()
	if writeErr != nil {
		return writeErr
	}
	if closeErr != nil {
		return closeErr
	}
	return os.Rename(f.Name(), "fluxnode.json")
}
