// loadgen is a closed-loop HTTP load generator: C workers, each sending its next
// request as soon as the previous one completes. It prints one JSON object.
package main

import (
	"bytes"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"math/rand/v2"
	"net/http"
	"os"
	"slices"
	"sync"
	"time"
)

var statuses = []string{"SCHEDULED", "BOARDING", "AIRBORNE", "LANDED", "CANCELLED"}

// next picks one request from the mix: 55% read one, 20% list twenty,
// 10% aggregate, 10% create, 5% update.
func next(r *rand.Rand, base string) *http.Request {
	id := 1 + r.IntN(50000)
	tail := fmt.Sprintf("N%04dSP", 1+r.IntN(500))
	method, path, body := http.MethodGet, "", ""
	switch p := r.IntN(100); {
	case p < 55:
		path = fmt.Sprintf("/api/flights/%d", id)
	case p < 75:
		path = fmt.Sprintf("/api/flights?status=%s&after=%d&size=20", statuses[r.IntN(5)], id)
	case p < 85:
		path = "/api/aircraft/" + tail + "/summary"
	case p < 95:
		dep := time.Now().Add(time.Duration(1+r.IntN(1000)) * time.Hour).UTC()
		method, path = http.MethodPost, "/api/flights"
		body = fmt.Sprintf(`{"callsign":"SPG%d","tailNumber":"%s","origin":"K%03d","destination":"K%03d","departure":"%s","arrival":"%s","passengers":%d}`,
			r.IntN(10000), tail, 1+r.IntN(200), 1+r.IntN(200), dep.Format(time.RFC3339), dep.Add(2*time.Hour).Format(time.RFC3339), r.IntN(170))
	default:
		method, path = http.MethodPatch, fmt.Sprintf("/api/flights/%d/status", id)
		body = fmt.Sprintf(`{"status":"%s"}`, statuses[r.IntN(5)])
	}
	req, _ := http.NewRequest(method, base+path, bytes.NewBufferString(body))
	if body != "" {
		req.Header.Set("Content-Type", "application/json")
	}
	return req
}

func main() {
	base := flag.String("url", "http://app:8080", "base URL")
	workers := flag.Int("c", 16, "concurrent connections")
	warmup := flag.Duration("warmup", 30*time.Second, "load applied before measuring")
	duration := flag.Duration("d", 30*time.Second, "measured duration")
	flag.Parse()

	client := &http.Client{
		Timeout:   10 * time.Second,
		Transport: &http.Transport{MaxIdleConnsPerHost: *workers},
	}
	start := time.Now()
	from, to := start.Add(*warmup), start.Add(*warmup+*duration)

	var mu sync.Mutex
	var all []float64
	var errors, warmupErrors int
	firstError := ""

	var wg sync.WaitGroup
	for w := range *workers {
		wg.Go(func() {
			r := rand.New(rand.NewPCG(42, uint64(w)))
			var lat []float64
			errs, warm, first := 0, 0, ""
			for time.Now().Before(to) {
				t0 := time.Now()
				resp, err := client.Do(next(r, *base))
				ok := err == nil && resp.StatusCode < 300
				if err == nil {
					io.Copy(io.Discard, resp.Body)
					resp.Body.Close()
				}
				if !ok && first == "" {
					if err != nil {
						first = err.Error()
					} else {
						first = resp.Status
					}
				}
				switch {
				case t0.Before(from) && !ok:
					warm++
				case t0.Before(from):
				case !ok:
					errs++
				default:
					lat = append(lat, float64(time.Since(t0).Microseconds())/1000)
				}
				if err != nil {
					time.Sleep(50 * time.Millisecond) // don't spin on a dead server
				}
			}
			mu.Lock()
			defer mu.Unlock()
			all = append(all, lat...)
			errors += errs
			warmupErrors += warm
			if firstError == "" {
				firstError = first
			}
		})
	}
	wg.Wait()

	slices.Sort(all)
	pct := func(p float64) float64 {
		if len(all) == 0 {
			return 0
		}
		return all[min(len(all)-1, int(p*float64(len(all))))]
	}
	json.NewEncoder(os.Stdout).Encode(map[string]any{
		"requests": len(all), "errors": errors, "warmup_errors": warmupErrors, "first_error": firstError,
		"rps": float64(len(all)) / duration.Seconds(), "p50_ms": pct(0.50), "p99_ms": pct(0.99), "max_ms": pct(1),
	})
}
