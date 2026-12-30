#!/bin/sh
set -e
cd "$(dirname "$0")"
blood build app.main -o bin/app
