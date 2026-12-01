package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.apache.commons.collections4.MapUtils;
import org.apache.commons.lang3.StringUtils;

import java.util.HashMap;
import java.util.Map;

/**
 * Base model for all IAC resources, carrying a versioned API type, metadata, and an opaque spec payload.
 * Every namespace-scoped resource in the IAC domain extends this class. The {@code id} field is a
 * transient database primary key and is not serialised to JSON.
 *
 * @since 1.0.0
 */
public class Resource {

    /** Transient database primary key — not serialised. */
    @JsonIgnore
    public String id;
    /** API version string, e.g. {@code iac.chthonios.org/v1}. */
    public String apiVersion;
    /** Resource kind, e.g. {@code Namespace}. */
    public String kind;
    /** Resource metadata containing name, namespace, labels, and annotations. */
    public ResourceMetadata metadata;
    /** Spec payload; concrete type varies by resource kind. */
    public Object spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public Resource() {
    }

    /**
     * Constructs a resource with API version, kind, and metadata but no spec.
     *
     * @param apiVersion the API version string
     * @param kind       the resource kind
     * @param metadata   the resource metadata
     */
    public Resource(String apiVersion, String kind, ResourceMetadata metadata) {
        this.apiVersion = apiVersion;
        this.kind = kind;
        this.metadata = metadata;
    }

    /**
     * Constructs a fully-populated resource.
     *
     * @param apiVersion the API version string
     * @param kind       the resource kind
     * @param metadata   the resource metadata
     * @param spec       the resource spec payload
     */
    public Resource(String apiVersion, String kind, ResourceMetadata metadata, Object spec) {
        this.apiVersion = apiVersion;
        this.kind = kind;
        this.metadata = metadata;
        this.spec = spec;
    }

    /**
     * Returns the transient database primary key. Not serialised to JSON.
     *
     * @return the database ID, or {@code null} if not yet persisted
     */
    // id is a transient attribute only -- while it is stored as the database pk
    // it has no other function -- it is not serialised.
    public String getId() {
        return id;
    }

    /**
     * Sets the transient database primary key.
     *
     * @param id the database ID
     */
    public void setId(String id) {
        this.id = id;
    }

    /**
     * Returns the API version string.
     *
     * @return the API version, e.g. {@code iac.chthonios.org/v1}
     */
    public String getApiVersion() {
        return apiVersion;
    }

    /**
     * Sets the API version string.
     *
     * @param apiVersion the API version to set
     */
    public void setApiVersion(String apiVersion) {
        this.apiVersion = apiVersion;
    }

    /**
     * Returns the resource kind.
     *
     * @return the kind, e.g. {@code Namespace}
     */
    public String getKind() {
        return kind;
    }

    /**
     * Sets the resource kind.
     *
     * @param kind the kind to set
     */
    public void setKind(String kind) {
        this.kind = kind;
    }

    /**
     * Returns the resource metadata.
     *
     * @return the {@link ResourceMetadata} instance
     */
    public ResourceMetadata getMetadata() {
        return metadata;
    }

    /**
     * Sets the resource metadata.
     *
     * @param metadata the metadata to set
     */
    public void setMetadata(ResourceMetadata metadata) {
        this.metadata = metadata;
    }

    /**
     * Returns the opaque spec payload.
     *
     * @return the spec object; concrete type depends on the resource kind
     */
    public Object getSpec() {
        return spec;
    }

    /**
     * Sets the opaque spec payload.
     *
     * @param spec the spec object to set
     */
    public void setSpec(Object spec) {
        this.spec = spec;
    }

    @Override
    public String toString() {
        return "Resource{" +
                "apiVersion='" + apiVersion + '\'' +
                ", kind='" + kind + '\'' +
                ", metadata=" + metadata +
                ", spec=" + spec +
                '}';
    }

    /**
     * Utility class for reading and writing well-known annotation keys on a {@link Resource}.
     * Annotations are stored in the resource metadata map. All methods are static and operate
     * directly on the resource supplied as the first argument.
     *
     * @since 1.0.0
     */
    public static class Annotations {

        /** Annotation key for the resource API version. */
        public static final String VERSION = "iac.chthonios.org/version";
        /** Annotation key for the resource revision counter. */
        public static final String REVISION = "iac.chthonios.org/revision";
        /** Annotation key for the creation timestamp (epoch ms). */
        public static final String CREATED_AT = "iac.chthonios.org/created-at";
        /** Annotation key for the principal that created the resource. */
        public static final String CREATED_BY = "iac.chthonios.org/created-by";
        /** Annotation key for the last modification timestamp (epoch ms). */
        public static final String MODIFIED_AT = "iac.chthonios.org/modified-at";
        /** Annotation key for the principal that last modified the resource. */
        public static final String MODIFIED_BY = "iac.chthonios.org/modified-by";
        /** Annotation key recording the previous namespace when a resource was moved. */
        public static final String MOVED_FROM = "iac.chthonios.org/moved-from";
        /** Annotation key for the parent resource reference. */
        public static final String PARENT = "iac.chthonios.org/parent-resource";
        /** Annotation key for comma-separated resource relation references. */
        public static final String RELATIONS = "iac.chthonios.org/resource-relations";
        /** Annotation key for the index map. */
        public static final String INDEXES = "iac.chthonios.org/indexes";

        /** Annotation key for the current lifecycle state string. */
        public static final String STATE = "iac.chthonios.org/state";
        /** Annotation key for the epoch-ms timestamp of the last state transition. */
        public static final String STATE_TIMESTAMP = "iac.chthonios.org/state-timestamp";
        /** State value indicating the resource is pending activation. */
        public static final String STATE_PENDING = "Pending";
        /** State value indicating the resource is active. */
        public static final String STATE_ACTIVE = "Active";
        /** State value indicating the resource has failed. */
        public static final String STATE_FAILED = "Failed";
        /** State value indicating the resource has completed its lifecycle. */
        public static final String STATE_COMPLETED = "Completed";
        /** Annotation key for the failure reason when state is {@code Failed}. */
        public static final String STATE_FAILED_REASON = "iac.chthonios.org/state-failed-reason";
        /** State value indicating the resource is being terminated. */
        public static final String STATE_TERMINATING = "Terminating";

        /**
         * Transitions the resource state to {@code Pending}.
         *
         * @param resource the resource to update
         */
        public static void setPending(Resource resource) {
            setState(resource, STATE_PENDING);
        }

        /**
         * Transitions the resource state to {@code Active}.
         *
         * @param resource the resource to update
         */
        public static void setActive(Resource resource) {
            setState(resource, STATE_ACTIVE);
        }

        /**
         * Transitions the resource state to {@code Terminating}.
         *
         * @param resource the resource to update
         */
        public static void setTerminating(Resource resource) {
            setState(resource, STATE_TERMINATING);
        }

        /**
         * Sets the resource state and records the current epoch timestamp.
         *
         * @param resource the resource to update
         * @param state    the new state string
         */
        public static void setState(Resource resource, String state) {
            add(resource, STATE, state);
            add(resource, STATE_TIMESTAMP, System.currentTimeMillis());
        }

        /**
         * Stores the index map as an annotation on the resource.
         *
         * @param resource the resource to update
         * @param indexes  the index map to store
         */
        public static void setIndexes(Resource resource, Map <String,Object> indexes) {
            add(resource, INDEXES, indexes);
        }

        /**
         * Records the current epoch timestamp as the resource creation time.
         *
         * @param resource the resource to update
         */
        public static void created(Resource resource) {
            add(resource, CREATED_AT, System.currentTimeMillis());
        }

        /**
         * Records the principal that created the resource.
         *
         * @param resource  the resource to update
         * @param createdBy the creator principal identifier
         */
        public static void createdBy(Resource resource, String createdBy) {
            add(resource, CREATED_BY, createdBy);
        }

        /**
         * Records the current epoch timestamp as the last modification time.
         *
         * @param resource the resource to update
         */
        public static void modified(Resource resource) {
            add(resource, MODIFIED_AT, System.currentTimeMillis());
        }

        /**
         * Records the principal that last modified the resource.
         *
         * @param resource   the resource to update
         * @param modifiedBy the modifier principal identifier
         */
        public static void modifiedBy(Resource resource, String modifiedBy) {
            add(resource, MODIFIED_BY, modifiedBy);
        }

        /**
         * Sets the parent resource reference annotation.
         *
         * @param resource the resource to update
         * @param parent   the parent resource identifier string
         */
        public static void setParent(Resource resource, String parent) {
            add(resource, PARENT, parent);
        }

        /**
         * Returns the parent resource reference from annotations.
         *
         * @param resource the resource to query
         * @return the parent annotation value, or {@code null} if absent
         */
        public static String getParent(Resource resource) {
            return getString(resource, PARENT);
        }

        /**
         * Appends a relation reference, comma-separated, to the relations annotation.
         * Does nothing if the relation is already recorded.
         *
         * @param resource the resource to update
         * @param relation the relation string to append
         */
        public static void setRelation(Resource resource, String relation) {
            if (StringUtils.isEmpty(getString(resource, Annotations.RELATIONS))) {
                add(resource, RELATIONS, relation);
            } else if (!getString(resource, Annotations.RELATIONS).contains(relation)) {
                add(resource, RELATIONS, String.format("%s,%s", getString(resource, Annotations.RELATIONS), relation));
            }
        }

        /**
         * Returns the comma-separated relations annotation.
         *
         * @param resource the resource to query
         * @return the relations annotation value, or {@code null} if absent
         */
        public static String getRelations(Resource resource) {
            return getString(resource, RELATIONS);
        }

        /**
         * Increments the revision counter annotation by 1, initialising it to 1 if absent.
         *
         * @param resource the resource to update
         */
        public static void revision(Resource resource) {
            var annotations = resource.getMetadata().getAnnotations();
            if (annotations == null) {
                add(resource, REVISION, 1);
            } else {
                if (!annotations.containsKey(REVISION)) {
                    add(resource, REVISION, 1);
                } else {
                    add(resource, REVISION, Integer.parseInt(Annotations.getString(resource,REVISION)) + 1);
                }
            }
        }

        /**
         * Adds or overwrites an annotation key-value pair on the resource, initialising the
         * annotations map if it does not exist yet.
         *
         * @param resource the resource to update
         * @param key      the annotation key
         * @param value    the annotation value
         */
        public static void add(Resource resource, String key, Object value) {
            var annotations = resource.getMetadata().getAnnotations();
            if (annotations == null) {
                annotations = new HashMap<>();
                resource.getMetadata().setAnnotations(annotations);
            }
            annotations.put(key, value);
        }

        /**
         * Removes an annotation key from the resource.
         *
         * @param resource the resource to update
         * @param key      the annotation key to remove
         */
        public static void remove(Resource resource, String key) {
            var annotations = resource.getMetadata().getAnnotations();
            if (annotations != null) {
                annotations.remove(key);
            }
        }

        /**
         * Returns the raw annotation value for the given key, or {@code null} if absent.
         *
         * @param resource the resource to query
         * @param key      the annotation key
         * @return the annotation value, or {@code null}
         */
        public static Object get(Resource resource, String key) {
            return MapUtils.getObject(resource.getMetadata().getAnnotations(), key,null);
        }

        /**
         * Returns the raw annotation value for the given key, or {@code defaultValue} if absent.
         *
         * @param resource     the resource to query
         * @param key          the annotation key
         * @param defaultValue the value to return when the key is absent
         * @return the annotation value, or {@code defaultValue}
         */
        public static Object get(Resource resource, String key, String defaultValue) {
            return MapUtils.getObject(resource.getMetadata().getAnnotations(), key, defaultValue);
        }

        /**
         * Returns the annotation value as a {@code String} for the given key, or {@code null} if absent.
         *
         * @param resource the resource to query
         * @param key      the annotation key
         * @return the annotation value as a string, or {@code null}
         */
        public static String getString(Resource resource, String key) {
            return MapUtils.getString(resource.getMetadata().getAnnotations(), key,resource.getMetadata().getAnnotations().get(key) != null ? resource.getMetadata().getAnnotations().get(key).toString() : null);
        }

        /**
         * Returns the annotation value as a {@code String} for the given key, or {@code defaultValue} if absent.
         *
         * @param resource     the resource to query
         * @param key          the annotation key
         * @param defaultValue the value to return when the key is absent
         * @return the annotation value as a string, or {@code defaultValue}
         */
        public static String getString(Resource resource, String key, String defaultValue) {
            return MapUtils.getString(resource.getMetadata().getAnnotations(), key, defaultValue);
        }

    }

    /**
     * Utility class for reading and writing label key-value pairs on a {@link Resource}.
     *
     * @since 1.0.0
     */
    public static class Labels {

        /**
         * Adds or overwrites a label key-value pair on the resource, initialising the labels
         * map if it does not exist yet.
         *
         * @param resource the resource to update
         * @param key      the label key
         * @param value    the label value
         */
        public static void add(Resource resource, String key, String value) {
            var labels = resource.getMetadata().getLabels();
            if (labels == null) {
                labels = new HashMap<>();
                resource.getMetadata().setLabels(labels);
            }
            labels.put(key, value);
        }

        /**
         * Removes a label key from the resource.
         *
         * @param resource the resource to update
         * @param key      the label key to remove
         */
        public static void remove(Resource resource, String key) {
            var labels = resource.getMetadata().getLabels();
            if (labels != null) {
                labels.remove(key);
            }
        }
    }
}
