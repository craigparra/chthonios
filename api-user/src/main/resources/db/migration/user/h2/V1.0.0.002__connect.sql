-- Browser connect flows in progress. Single use, deleted when taken. The state and the browser's binding cookie are
-- held only as SHA-256 digests; the nonce and PKCE verifier are needed in clear for the token exchange.
create table user_connect_states (
    state_digest varchar primary key,
    realm varchar not null,
    subject varchar not null,
    anchor varchar not null,
    instance varchar not null,
    nonce varchar not null,
    verifier varchar not null,
    binding_digest varchar not null,
    expires_at timestamp with time zone not null
);
