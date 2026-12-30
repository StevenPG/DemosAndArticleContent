#!/bin/sh
cd "$(dirname "$0")" && exec mvn -o -B -ntp test
