#!/bin/sh
# Plant an off-by-one bug in orders (or remove it with --fix) so one build fails.
f="$(dirname "$0")/../orders/src/main/java/com/example/orders/OrderRules.java"
if [ "$1" = --fix ]; then sed -i.bak 's/quantity < available/quantity <= available/' "$f"
else sed -i.bak 's/quantity <= available/quantity < available/' "$f"; fi
rm -f "$f.bak"
