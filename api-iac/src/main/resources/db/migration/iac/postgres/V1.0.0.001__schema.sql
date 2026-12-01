-- noinspection SqlNoDataSourceInspectionForFile

-- =====
-- resources
-- =====

CREATE TABLE resources
(
    id            VARCHAR(512) NOT NULL,
    api_version   VARCHAR(512) NOT NULL,
    kind          VARCHAR(512) NOT NULL,
    namespace     VARCHAR(512) NOT NULL,
    name          VARCHAR(512) NOT NULL,
    labels        BYTEA,
    annotations   BYTEA,
    spec          BYTEA,

    -- specific calculated index fields
    created_at    BIGINT,
    created_by    VARCHAR(512),
    modified_at   BIGINT,
    modified_by   VARCHAR(512),
    revision      BIGINT,
    state         VARCHAR(512),

    -- custom calculated index fields
    s0            VARCHAR(512),
    s1            VARCHAR(512),
    s2            VARCHAR(512),
    s3            VARCHAR(512),
    s4            VARCHAR(512),
    s5            VARCHAR(512),
    s6            VARCHAR(512),
    s7            VARCHAR(512),
    s8            VARCHAR(512),
    s9            VARCHAR(512),
    i0            BIGINT,
    i1            BIGINT,
    i2            BIGINT,
    i3            BIGINT,
    i4            BIGINT,
    i5            BIGINT,
    i6            BIGINT,
    i7            BIGINT,
    i8            BIGINT,
    i9            BIGINT,
    f0            FLOAT,
    f1            FLOAT,
    f2            FLOAT,
    f3            FLOAT,
    f4            FLOAT,
    f5            FLOAT,
    f6            FLOAT,
    f7            FLOAT,
    f8            FLOAT,
    f9            FLOAT,
    b0            BOOLEAN,
    b1            BOOLEAN,
    b2            BOOLEAN,
    b3            BOOLEAN,
    b4            BOOLEAN,
    b5            BOOLEAN,
    b6            BOOLEAN,
    b7            BOOLEAN,
    b8            BOOLEAN,
    b9            BOOLEAN,

    -- specific calculated index fields
    parent        VARCHAR(512),
    relations     VARCHAR(2048),

    -- original-case values (kind/namespace/name are stored lower-cased)
    kind_val      VARCHAR(512),
    namespace_val VARCHAR(512),
    name_val      VARCHAR(512),

    PRIMARY KEY (id),
    UNIQUE (api_version, kind, namespace, name)
);

-- =====
-- resources_log
-- =====

CREATE TABLE resources_log
(
    timestamp     BIGINT NOT NULL,
    revision      BIGINT NOT NULL,
    subject       VARCHAR(512) NOT NULL,
    verb          VARCHAR(512) NOT NULL,
    id            VARCHAR(512) NOT NULL,
    api_version   VARCHAR(512) NOT NULL,
    kind          VARCHAR(512) NOT NULL,
    namespace     VARCHAR(512) NOT NULL,
    name          VARCHAR(512) NOT NULL,
    labels        BYTEA,
    annotations   BYTEA,
    spec          BYTEA,
    context       BYTEA,
    result        BYTEA,

    -- original-case values (kind/namespace/name are stored lower-cased)
    kind_val      VARCHAR(512),
    namespace_val VARCHAR(512),
    name_val      VARCHAR(512),

    PRIMARY KEY (id, timestamp, revision),
    UNIQUE (api_version, kind, namespace, name, timestamp)
);

-- =====
-- resources indexes
-- =====

CREATE INDEX idx_resources_namespace_name
    ON resources (namespace, name);

CREATE INDEX idx_resources_namespace
    ON resources (namespace);

CREATE INDEX idx_resources_kind
    ON resources (kind);

-- kind + name lookups (queryKindredResourcesWithName)
CREATE INDEX idx_resources_kind_name
    ON resources (kind, name);

-- sub-resource cascade lookups on delete (WHERE namespace = ? AND parent = ?)
CREATE INDEX idx_resources_namespace_parent
    ON resources (namespace, parent);

-- =====
-- resources_log indexes
-- =====

-- scoped purge / distinct-name scans (kind-led so it is usable when
-- api_version is wildcarded), plus timestamp cutoff for retention purges
CREATE INDEX idx_resources_log_kind_ns_name_ts
    ON resources_log (kind, namespace, name, timestamp);

-- global time-based retention sweeps (timestamp < cutoff)
CREATE INDEX idx_resources_log_timestamp
    ON resources_log (timestamp);

-- =====
-- Selector indexes for the configurable string index columns (s0..s9)
-- =====
--
-- The s0..s9 columns are populated per-kind by ResourceIndexPolicy expressions and are
-- queried only via selector filters that are ANDed onto a leading equality predicate:
-- either kind = ? (queryKindredResources / queryKindredResourcesWithName) or
-- namespace = ? (queryNamespaceResources). Each variant below leads with that equality
-- column and places the sN column last, which is the only index position where a range /
-- NOT IN / != selector can be applied; an IN selector on sN produces discrete spans.
--
-- The columns are sparse (only rows of kinds whose policy maps a selector to that column
-- are non-null), so each index is partial on sN IS NOT NULL to keep it small and to bound
-- the write amplification incurred on every resources insert/update.

-- kind-led: kind = ? AND sN <op> ?
CREATE INDEX idx_resources_kind_s0 ON resources (kind, s0) WHERE s0 IS NOT NULL;
CREATE INDEX idx_resources_kind_s1 ON resources (kind, s1) WHERE s1 IS NOT NULL;
CREATE INDEX idx_resources_kind_s2 ON resources (kind, s2) WHERE s2 IS NOT NULL;
CREATE INDEX idx_resources_kind_s3 ON resources (kind, s3) WHERE s3 IS NOT NULL;
CREATE INDEX idx_resources_kind_s4 ON resources (kind, s4) WHERE s4 IS NOT NULL;
CREATE INDEX idx_resources_kind_s5 ON resources (kind, s5) WHERE s5 IS NOT NULL;
CREATE INDEX idx_resources_kind_s6 ON resources (kind, s6) WHERE s6 IS NOT NULL;
CREATE INDEX idx_resources_kind_s7 ON resources (kind, s7) WHERE s7 IS NOT NULL;
CREATE INDEX idx_resources_kind_s8 ON resources (kind, s8) WHERE s8 IS NOT NULL;
CREATE INDEX idx_resources_kind_s9 ON resources (kind, s9) WHERE s9 IS NOT NULL;

-- namespace-led: namespace = ? AND sN <op> ?
CREATE INDEX idx_resources_namespace_s0 ON resources (namespace, s0) WHERE s0 IS NOT NULL;
CREATE INDEX idx_resources_namespace_s1 ON resources (namespace, s1) WHERE s1 IS NOT NULL;
CREATE INDEX idx_resources_namespace_s2 ON resources (namespace, s2) WHERE s2 IS NOT NULL;
CREATE INDEX idx_resources_namespace_s3 ON resources (namespace, s3) WHERE s3 IS NOT NULL;
CREATE INDEX idx_resources_namespace_s4 ON resources (namespace, s4) WHERE s4 IS NOT NULL;
CREATE INDEX idx_resources_namespace_s5 ON resources (namespace, s5) WHERE s5 IS NOT NULL;
CREATE INDEX idx_resources_namespace_s6 ON resources (namespace, s6) WHERE s6 IS NOT NULL;
CREATE INDEX idx_resources_namespace_s7 ON resources (namespace, s7) WHERE s7 IS NOT NULL;
CREATE INDEX idx_resources_namespace_s8 ON resources (namespace, s8) WHERE s8 IS NOT NULL;
CREATE INDEX idx_resources_namespace_s9 ON resources (namespace, s9) WHERE s9 IS NOT NULL;
