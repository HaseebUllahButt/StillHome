#!/usr/bin/env bash
# Save the StillIcons line from dumpsys activity top before and after scrolling.
# For the optional third sample, restart the process and wait for all icons.
set -euo pipefail
if (( $# < 2 || $# > 3 )); then
    echo "Usage: $0 before after [restart]" >&2
    exit 2
fi

fail() { echo "$1" >&2; exit 1; }
sample() {
    local line pattern
    pattern='StillIcons apps=([0-9]+) ready=([0-9]+) disk=([0-9]+) renders=([0-9]+) binds=([0-9]+) misses=([0-9]+)([[:space:]]|$)'
    line=$(grep 'StillIcons apps=' "$1") || fail "Missing icon counts in $1"
    [[ $line != *$'\n'* && $line =~ $pattern ]] || fail "Expected one icon sample in $1"
    apps=${BASH_REMATCH[1]}
    ready=${BASH_REMATCH[2]}
    disk=${BASH_REMATCH[3]}
    renders=${BASH_REMATCH[4]}
    binds=${BASH_REMATCH[5]}
    misses=${BASH_REMATCH[6]}
    (( apps > 0 && ready == apps )) || fail "Cache incomplete in $1"
}

sample "$1"
total=$apps
reads=$disk
draws=$renders
initial=$binds
cold=$misses
sample "$2"
(( apps == total )) || fail "App count changed during scrolling"
(( binds > initial )) || fail "No new icon bindings during scrolling"
(( misses == cold && disk == reads && renders == draws )) || fail "Icons reloaded or missed during scrolling"
echo "All $apps icons ready. $((binds-initial)) new bindings without misses, disk reads or renders."

if (( $# == 3 )); then
    sample "$3"
    (( apps == total && disk == apps && renders == 0 )) || fail "Restart did not restore all icons from disk"
    echo "Restart restored all $apps icons from disk."
fi
