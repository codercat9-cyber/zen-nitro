#!/usr/bin/env bash
# Run in a checkout of the requested Xray tag. Apply identical JSON support
# to the desktop checker and Android modules without modifying upstream.
set -euo pipefail
tag=${1:?Xray tag required}
shift
[[ $tag =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || exit 2
[[ $(git rev-parse HEAD) == "$(git rev-parse "$tag^{commit}")" ]] || { echo "Xray checkout does not match $tag" >&2; exit 1; }
[[ -z $(git status --porcelain --untracked-files=normal) ]] || { echo "Xray checkout has local changes" >&2; exit 1; }
action=${1:?Go subcommand required}
shift
if [[ $(printf '%s\n' v26.12.22 "$tag" | sort -V | head -1) != v26.12.22 ]]; then
    exec go "$action" "$@"
fi
compat=$(cd "$(dirname "$0")/xray-compat" && pwd)
overlay=$(mktemp)
trap 'rm -- "$overlay"' EXIT
jq -n --arg dst "$PWD/infra/conf" --arg src "$compat" \
    '{Replace: {($dst+"/zen_settings.go"):($src+"/zen_settings.go"),
                ($dst+"/zen_settings_test.go"):($src+"/zen_settings_test.go")}}' > "$overlay"
go "$action" -overlay="$overlay" "$@"
