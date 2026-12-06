# Sourced by the prod-DB copy scripts. Passkeys registered in the local environment live in the
# database that those scripts drop and replace with a production dump, so they are saved before
# the drop and merged back on top of the imported data afterwards.
#
# The caller defines `local_psql`, a function that runs psql against the local database
# (reading stdin, writing stdout, passing its arguments to psql), then calls:
#
#   save_local_passkeys <dir>      # before dropping the database
#   restore_local_passkeys <dir>   # after importing the dump
#
# The merge is additive: a passkey that production already has (same credential id) is left
# alone, and one whose user no longer exists in the imported data is skipped, since a passkey
# cannot exist without its account. Skipped rows are reported, never fatal.

save_local_passkeys() {
    local dir=$1
    local present
    present=$(local_psql -tAc "select to_regclass('spybot_userpasskey') is not null and to_regclass('spybot_webauthn_user_handle') is not null" 2>/dev/null || true)
    if [ "$present" != "t" ]; then
        echo "No local passkey tables found, nothing to preserve"
        return 0
    fi
    local cols
    cols=$(local_psql -tAc "select string_agg(quote_ident(column_name), ', ' order by ordinal_position) from information_schema.columns where table_schema = 'public' and table_name = 'spybot_userpasskey' and column_name <> 'id'")
    echo "$cols" > "$dir/passkey_columns"
    local_psql -c "\\copy (select handle, merged_user_id, created from spybot_webauthn_user_handle) to stdout" > "$dir/handles.tsv"
    local_psql -c "\\copy (select $cols from spybot_userpasskey) to stdout" > "$dir/passkeys.tsv"
    echo "Saved $(wc -l < "$dir/passkeys.tsv" | tr -d ' ') local passkey(s) to merge back after the import"
}

restore_local_passkeys() {
    local dir=$1
    [ -s "${dir}/passkeys.tsv" ] || return 0
    local cols
    cols=$(cat "$dir/passkey_columns")
    local has_tables
    has_tables=$(local_psql -tAc "select to_regclass('spybot_userpasskey') is not null and to_regclass('spybot_webauthn_user_handle') is not null")
    if [ "$has_tables" != "t" ]; then
        echo "Warning: the imported dump has no passkey tables yet (production is behind on migrations)." >&2
        echo "         Local passkeys were NOT restored; they are still in $dir" >&2
        return 0
    fi
    # Staging tables take the new schema's column types; the data goes in through them so that
    # the real tables can be filled with plain INSERT ... ON CONFLICT DO NOTHING. The id column is
    # left out on purpose: a local row's id could collide with a different production row.
    local_psql -v ON_ERROR_STOP=1 -c "drop table if exists keep_handle, keep_passkey;
        create table keep_handle as select handle, merged_user_id, created from spybot_webauthn_user_handle with no data;
        create table keep_passkey as select $cols from spybot_userpasskey with no data" > /dev/null
    local_psql -v ON_ERROR_STOP=1 -c "\\copy keep_handle from stdin" < "$dir/handles.tsv"
    local_psql -v ON_ERROR_STOP=1 -c "\\copy keep_passkey ($cols) from stdin" < "$dir/passkeys.tsv"
    local restored
    restored=$(local_psql -v ON_ERROR_STOP=1 -tA <<SQL
insert into spybot_webauthn_user_handle (handle, merged_user_id, created)
    select handle, merged_user_id, created from keep_handle
    where merged_user_id in (select id from spybot_mergeduser)
    on conflict (handle) do nothing;
with inserted as (
    insert into spybot_userpasskey ($cols)
        select $cols from keep_passkey
        where user_id in (select id from spybot_mergeduser)
          and user_handle in (select handle from spybot_webauthn_user_handle)
        on conflict (credential_id) do nothing
        returning 1
)
select count(*) from inserted;
drop table keep_handle, keep_passkey;
SQL
)
    # psql prints the INSERT's command tag before the count; the count is the last line.
    restored=$(echo "$restored" | tail -n 1)
    local saved
    saved=$(wc -l < "$dir/passkeys.tsv" | tr -d ' ')
    echo "Merged $restored of $saved local passkey(s) back (the rest already exist in production data or belong to users it lacks)"
}
