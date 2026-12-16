package org.chthonios.iac.service;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceListExpansion;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.model.rbac.Group;
import org.chthonios.iac.model.rbac.User;
import org.chthonios.iac.service.repository.AggregatingResourceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class QualifiedRepositoryTest {
    private static final String DIRECTORY = "rbac.chthonios.org/v1";
    private static final String CUSTOM = "example.test/v1";
    private final ResourceRepository db = mock(ResourceRepository.class);
    private final ResourceRepository ldap = mock(ResourceRepository.class);
    private final ResourceRegistry registry = mock(ResourceRegistry.class);
    private final ResourceRepository repository = new AggregatingResourceRepository(db, ldap, registry);
    private final ResourceSelectors selectors = new ResourceSelectors();

    @ParameterizedTest
    @ValueSource(strings = {"User", "Group", "Statement"})
    void explicitVersionReachesEveryDatabaseOperationWithoutResolution(String kind) throws Exception {
        repository.queryResource(CUSTOM, kind, "ns", "x");
        repository.queryResourceNames(CUSTOM, kind, List.of("ns"));
        repository.queryKindredResources(CUSTOM, kind, selectors);
        repository.queryNamespaceResources(CUSTOM, kind, "ns", selectors);
        repository.queryNamespaceResources(CUSTOM, kind, "ns", selectors, 1, 2);
        repository.queryKindredResourcesWithName(CUSTOM, kind, "x", selectors, 1, 2);
        repository.moveResource(CUSTOM, "ns", kind, "x", "other", "y");
        repository.deleteResource(CUSTOM, kind, "other", "y");
        selectors.setExpansion(new ResourceListExpansion("parent", 1));
        repository.queryKindredResources(CUSTOM, kind, selectors, 1, 2);
        verify(db).queryResource(CUSTOM, kind, "ns", "x");
        verify(db).queryResourceNames(CUSTOM, kind, List.of("ns"));
        verify(db).queryKindredResources(CUSTOM, kind, selectors);
        verify(db).queryNamespaceResources(CUSTOM, kind, "ns", selectors);
        verify(db).queryNamespaceResources(CUSTOM, kind, "ns", selectors, 1, 2);
        verify(db).queryKindredResourcesWithName(CUSTOM, kind, "x", selectors, 1, 2);
        verify(db).moveResource(CUSTOM, "ns", kind, "x", "other", "y");
        verify(db).deleteResource(CUSTOM, kind, "other", "y");
        verify(db).queryKindredResources(CUSTOM, kind, selectors, 1, 2);
        verifyNoInteractions(ldap, registry);
    }

    @Test
    void directoryKindsStayOnLdapIncludingTypedQueries() throws Exception {
        assertEquals(DIRECTORY, new User(null, null).getApiVersion());
        assertEquals(DIRECTORY, new Group(null, null).getApiVersion());
        repository.queryResource(DIRECTORY, "user", "", "bob");
        repository.queryResourceNames(DIRECTORY, "Group", List.of(""));
        repository.queryKindredResources(User.class);
        repository.queryKindredResources(Group.class);
        verify(ldap).queryResource(DIRECTORY, "user", "", "bob");
        verify(ldap).queryResourceNames(DIRECTORY, "Group", List.of(""));
        verify(ldap).queryKindredResources(User.class);
        verify(ldap).queryKindredResources(Group.class);
        selectors.setExpansion(new ResourceListExpansion("parent", 1));
        assertThrows(BadRequestException.class, () -> repository.queryKindredResources(DIRECTORY, "Group", selectors, 0, 1));
        verifyNoInteractions(db, registry);
    }

    @Test
    void writesNeverStoreDirectoryProjectionsAsCustomData() throws Exception {
        var directory = new User(null, null);
        var custom = new Resource(CUSTOM, "User", null);
        repository.storeResource(directory);
        repository.storeResource(directory, false);
        repository.storeUpdate(directory);
        verify(ldap).storeResource(directory);
        verify(ldap).storeResource(directory, false);
        verify(ldap).storeUpdate(directory);
        verifyNoInteractions(db, registry);
        repository.storeResource(custom);
        verify(db).storeResource(custom);
        when(registry.getApiVersion("User")).thenThrow(new BadRequestException("ambiguous"));
        assertThrows(BadRequestException.class, () -> repository.storeResource(new Resource(null, "User", null)));
    }

    @Test
    void missingVersionResolvesBeforeAnyBackendIsSelected() throws Exception {
        when(registry.getApiVersion("User")).thenThrow(new BadRequestException("ambiguous"));
        assertThrows(BadRequestException.class, () -> repository.queryKindredResources("User", 0, 1));
        assertThrows(BadRequestException.class, () -> repository.queryKindredResources("User", selectors));
        assertThrows(BadRequestException.class, () -> repository.queryKindredResourcesWithName("User", "bob", selectors, 0, 1));
        assertThrows(BadRequestException.class, () -> repository.queryResource("", "User", "", "bob"));
        verifyNoInteractions(db, ldap);
        when(registry.getApiVersion("Thing")).thenReturn(CUSTOM);
        repository.queryKindredResources(null, "Thing", selectors, 0, 1);
        verify(db).queryKindredResources(CUSTOM, "Thing", selectors, 0, 1);
    }
}
