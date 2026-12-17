create table inbox (
    realm varchar not null,
    kind varchar not null check (kind in ('PERSONAL', 'NAMED')),
    name varchar not null,
    high_water bigint not null default 0,
    high_marker uuid not null,
    replay_floor bigint not null default 0,
    floor_marker uuid not null,
    check (replay_floor >= 0 and high_water >= replay_floor),
    primary key (realm, kind, name)
);

create table inbox_message (
    realm varchar not null,
    kind varchar not null,
    name varchar not null,
    message_id uuid not null,
    seq bigint not null,
    content varchar not null,
    subject varchar,
    data_json varchar,
    source varchar not null,
    created_at timestamp with time zone not null,
    expires_at timestamp with time zone not null,
    primary key (realm, kind, name, message_id),
    foreign key (realm, kind, name) references inbox (realm, kind, name)
);
create unique index inbox_newest on inbox_message (realm, kind, name, seq desc);
create index inbox_expiry on inbox_message (expires_at);

create table inbox_interaction (
    realm varchar not null,
    kind varchar not null,
    name varchar not null,
    message_id uuid not null,
    viewer varchar not null,
    seen_at timestamp with time zone,
    dismissed_at timestamp with time zone,
    primary key (realm, kind, name, message_id, viewer),
    foreign key (realm, kind, name, message_id)
        references inbox_message (realm, kind, name, message_id) on delete cascade
);

create table inbox_acknowledgment (
    realm varchar not null,
    kind varchar not null,
    name varchar not null,
    message_id uuid not null,
    actor varchar not null,
    acknowledged_at timestamp with time zone not null,
    primary key (realm, kind, name, message_id),
    foreign key (realm, kind, name, message_id)
        references inbox_message (realm, kind, name, message_id) on delete cascade
);

-- Events, including expiry tombstones, can outlive their message.
create table inbox_event (
    realm varchar not null,
    kind varchar not null,
    name varchar not null,
    seq bigint not null,
    marker uuid not null,
    message_id uuid not null,
    event_type varchar not null,
    viewer varchar,
    actor varchar,
    event_at timestamp with time zone not null,
    primary key (realm, kind, name, seq),
    foreign key (realm, kind, name) references inbox (realm, kind, name)
);
create index inbox_event_age on inbox_event (event_at);
