#!/bin/sh
set -e
cd "$(dirname "$0")"
go vet ./...
go build -o bin/app .
