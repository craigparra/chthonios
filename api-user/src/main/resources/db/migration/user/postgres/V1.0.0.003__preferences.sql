-- One preference document per person, versioned for optimistic concurrency. subject_key (lower case) identifies the
-- subject; subject keeps the display spelling. The anchor is the source-qualified anchor of the person who wrote it.
create table user_preferences (
    realm varchar not null,
    subject varchar not null,
    subject_key varchar not null,
    anchor varchar not null,
    version bigint not null,
    document varchar not null,
    updated_at timestamp with time zone not null,
    primary key (realm, subject_key)
);

-- A group's delivery channel per link instance. group_key (lower case) identifies the group; group_name keeps the
-- display spelling.
create table user_group_links (
    realm varchar not null,
    group_name varchar not null,
    group_key varchar not null,
    instance varchar not null,
    target varchar not null,
    asserted_by varchar not null,
    asserted_at timestamp with time zone not null,
    primary key (realm, group_key, instance)
);
