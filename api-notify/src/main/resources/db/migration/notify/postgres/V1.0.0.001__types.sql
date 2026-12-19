-- A realm administrator's replacement of one notification type. The definition is the whole type (defaults and
-- floors) as JSON; it replaces the configured type of the same name or adds a new one.
create table notify_type_overrides (
    realm varchar not null,
    type varchar not null,
    definition varchar not null,
    updated_by varchar not null,
    updated_at timestamp with time zone not null,
    primary key (realm, type)
);
