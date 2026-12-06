#!/usr/bin/env bash
# Copies the production database into the local Docker stack's Postgres container. Passkeys
# registered locally are saved first and merged back afterwards (scripts/keep_local_passkeys.sh).
set -euo pipefail

LOCAL_DB_CONTAINER=${LOCAL_DB_CONTAINER:-spybot2-db-1}

local_psql() {
    docker exec -i "$LOCAL_DB_CONTAINER" psql -U postgres -d spybot -q "$@"
}
# shellcheck source=keep_local_passkeys.sh
source "$(dirname "${BASH_SOURCE[0]}")/keep_local_passkeys.sh"

temp_file=$(mktemp)
echo $temp_file
ssh elcheapo -C "docker exec spybot-app-rlbkhw-db-1 pg_dump -U postgres spybot" > $temp_file

keep_dir=$(mktemp -d)
save_local_passkeys "$keep_dir"

docker cp $temp_file $LOCAL_DB_CONTAINER:/import_dump.sql
docker exec --user postgres $LOCAL_DB_CONTAINER dropdb -f --if-exists spybot
docker exec --user postgres $LOCAL_DB_CONTAINER createdb spybot
docker exec $LOCAL_DB_CONTAINER psql -U postgres spybot -f /import_dump.sql

restore_local_passkeys "$keep_dir"
rm -rf "$keep_dir"
rm "${temp_file}"
