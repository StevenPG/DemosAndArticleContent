#!/bin/sh
cd "$(dirname "$0")" && exec cargo test --offline
