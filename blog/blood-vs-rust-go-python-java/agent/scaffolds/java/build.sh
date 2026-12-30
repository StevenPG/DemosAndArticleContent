#!/bin/sh
set -e
cd "$(dirname "$0")"
mvn -o -q -B -DskipTests package
