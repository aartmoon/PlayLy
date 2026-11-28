#!/usr/bin/env bash
set -euo pipefail

cd -- "$(dirname -- "${BASH_SOURCE[0]}")"

if [[ ${SSH_ORIGINAL_COMMAND+x} ]]; then
    if [[ "$SSH_ORIGINAL_COMMAND" =~ ^deploy\ ([1-9][0-9]*)\ ([0-9a-f]{40})$ ]]; then
        set -- "${BASH_REMATCH[1]}" "${BASH_REMATCH[2]}"
    else
        echo 'Expected an SSH command of the form: deploy <workflow run number> <commit SHA>' >&2
        exit 2
    fi
fi

if [[ $# != 2 || ! "$1" =~ ^[1-9][0-9]*$ || ! "$2" =~ ^[0-9a-f]{40}$ ]]; then
    echo "Usage: $0 <workflow run number> <commit SHA>" >&2
    exit 2
fi
run=$1
sha=$2
exec 9>.release.lock
flock -w 600 9

override=compose.override.yaml
marker='# Managed by PlayLy, workflow run '
applied_run=0
if [[ -e "$override" ]]; then
    IFS= read -r first_line < "$override"
    applied_run=${first_line#"$marker"}
    if [[ "$first_line" == '# Managed by PlayLy sync-release.sh, workflow run '* ]]; then
        applied_run=${first_line#'# Managed by PlayLy sync-release.sh, workflow run '}
    fi
    if [[ "$first_line" == "$applied_run" || ! "$applied_run" =~ ^[1-9][0-9]*$ ]]; then
        echo "Refusing to replace an unmanaged $override" >&2
        exit 1
    fi
fi

if (( run <= applied_run )); then
    echo "PlayLy already deployed workflow run $applied_run."
    exit 0
fi

write_override() {
    printf '%s%s\nservices:\n  core:\n    image: %s\n  ai:\n    image: %s\n  runner:\n    image: %s\n' \
        "$marker" "$run" "$1" "$2" "$3"
}

core="artshar/playly-core:sha-$sha"
ai="artshar/playly-ai:sha-$sha"
next=$(mktemp .compose.release.XXXXXX)
rollback=''
trap 'rm -f -- "$next" "${rollback:-$next}"' EXIT
rollback=$(mktemp .compose.rollback.XXXXXX)
write_override "$core" "$ai" "$ai" > "$next"

services=(core ai runner)
compose_next=(docker compose -f compose.yaml -f "$next")
echo "Preparing PlayLy workflow run $run (sha-$sha)."
"${compose_next[@]}" pull core ai

for service in "${services[@]}"; do
    container=$(docker compose ps --all --quiet "$service")
    previous_image=$(docker inspect --format '{{.Image}}' "$container")
    docker image tag "$previous_image" "playly-rollback/$service:previous"
done
write_override playly-rollback/core:previous playly-rollback/ai:previous \
    playly-rollback/runner:previous > "$rollback"

core_address=$(docker compose port traefik 8080)
check_core() {
    curl -fsS --retry 15 --retry-all-errors --retry-delay 2 --max-time 5 \
        "http://$core_address/actuator/health" | jq -e '.status == "UP"' >/dev/null
}

up=(up -d --no-deps --no-build --pull never --wait --wait-timeout 180)
if "${compose_next[@]}" "${up[@]}" "${services[@]}" && check_core &&
    mv -f -- "$next" "$override"; then
    echo "Deployed PlayLy sha-$sha."
else
    echo "PlayLy rollout failed, restoring the previous images." >&2
    docker compose -f compose.yaml -f "$rollback" "${up[@]}" "${services[@]}"
    check_core
    exit 1
fi
