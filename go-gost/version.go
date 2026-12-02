package main

const nodeVersion = "1.2.9"

var (
	version = "3.1.0"
	// Release builds set this through ldflags using UTC, in YYYYMMDDTHHMMSSZ format.
	buildTimestamp string
)

func versionWithBuildTimestamp(base string) string {
	if buildTimestamp == "" {
		return base
	}
	// Keep the first three dot-separated components numeric for older panels.
	return base + "." + buildTimestamp
}
