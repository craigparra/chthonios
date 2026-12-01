package org.chthonios.iac.core;

import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.service.repository.AbstractResourceRepository;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("unit-test")
public class ResourceLabelSelectorTests {

    @Test
    public void labelSelectorDoesNotMatchEmptyLabelSet() {
        var labels = new HashMap<String, String>();
        var selectors = List.of("somekey");
        var resourceSelectors = new ResourceSelectors(selectors);
        var match = AbstractResourceRepository.selectorsMatchLabels(resourceSelectors, labels);
        Assertions.assertFalse(match);
    }

    @Test
    public void equalityDoesNotMatchEmptyLabelSet() {
        var labels = new HashMap<String, String>();
        var selectors = List.of("somekey=somevalue");
        var resourceSelectors = new ResourceSelectors(selectors);
        var match = AbstractResourceRepository.selectorsMatchLabels(resourceSelectors, labels);
        Assertions.assertFalse(match);
    }

    @Test
    public void inequalityDoesNotMatchEmptyLabelSet() {
        var labels = new HashMap<String, String>();
        var selectors = List.of("somekey!=somevalue");
        var resourceSelectors = new ResourceSelectors(selectors);
        var match = AbstractResourceRepository.selectorsMatchLabels(resourceSelectors, labels);
        Assertions.assertFalse(match);
    }

    @Test
    public void notExistsMatchesEmptyLabelSet() {
        var labels = new HashMap<String, String>();
        var selectors = List.of("!somekey");
        var resourceSelectors = new ResourceSelectors(selectors);
        var match = AbstractResourceRepository.selectorsMatchLabels(resourceSelectors, labels);
        Assertions.assertTrue(match);
    }

    @Test
    public void emptySelectorsMatch() {
        var labels = Map.of("somekey", "somevalue");
        var selectors = new ArrayList<String>();
        var resourceSelectors = new ResourceSelectors(selectors);
        var match = AbstractResourceRepository.selectorsMatchLabels(resourceSelectors, labels);
        Assertions.assertTrue(match);
    }

    @Test
    public void labelSelectorRegex() {
        var selectors = AbstractResourceRepository.splitLabelSelectorString("       partition     in (    customerA,   customerB   )    ,      environment      != qa  , x      == y   ,  a =   b");
        Assertions.assertEquals("partition in (customerA,customerB)", selectors.get(0));
        Assertions.assertEquals("environment!=qa", selectors.get(1));
        Assertions.assertEquals("x==y", selectors.get(2));
        Assertions.assertEquals("a=b", selectors.get(3));
    }

    @Test
    public void selectorMatchesLabel() {
        Assertions.assertTrue(AbstractResourceRepository.selectorMatchesLabel("a=b", "a", "b"));
        Assertions.assertFalse(AbstractResourceRepository.selectorMatchesLabel("a=b", "a", "c"));
        Assertions.assertFalse(AbstractResourceRepository.selectorMatchesLabel("a=b", "c", "b"));

        Assertions.assertTrue(AbstractResourceRepository.selectorMatchesLabel("a==b", "a", "b"));
        Assertions.assertFalse(AbstractResourceRepository.selectorMatchesLabel("a==b", "a", "c"));
        Assertions.assertFalse(AbstractResourceRepository.selectorMatchesLabel("a==b", "c", "b"));

        Assertions.assertTrue(AbstractResourceRepository.selectorMatchesLabel("a!=b", "a", "a"));
        Assertions.assertFalse(AbstractResourceRepository.selectorMatchesLabel("a!=b", "a", "b"));
        Assertions.assertFalse(AbstractResourceRepository.selectorMatchesLabel("a!=b", "c", "b"));

        Assertions.assertTrue(AbstractResourceRepository.selectorMatchesLabel("a in (b)", "a", "b"));
        Assertions.assertTrue(AbstractResourceRepository.selectorMatchesLabel("a in (a,b,c)", "a", "b"));
        Assertions.assertFalse(AbstractResourceRepository.selectorMatchesLabel("a in (c)", "a", "b"));
        Assertions.assertFalse(AbstractResourceRepository.selectorMatchesLabel("a in (c,a,z)", "a", "b"));

        Assertions.assertTrue(AbstractResourceRepository.selectorMatchesLabel("a notin (b)", "a", "c"));
        Assertions.assertTrue(AbstractResourceRepository.selectorMatchesLabel("a notin (a,b,x)", "a", "c"));
        Assertions.assertFalse(AbstractResourceRepository.selectorMatchesLabel("a notin (c)", "a", "c"));
        Assertions.assertFalse(AbstractResourceRepository.selectorMatchesLabel("a notin (c,a,b)", "a", "c"));

        Assertions.assertTrue(AbstractResourceRepository.selectorMatchesLabel("!a", "b", "c"));
        Assertions.assertTrue(AbstractResourceRepository.selectorMatchesLabel("!a", "b", null));
        Assertions.assertFalse(AbstractResourceRepository.selectorMatchesLabel("!a", "a", "c"));
        Assertions.assertFalse(AbstractResourceRepository.selectorMatchesLabel("!a", "a", null));

        Assertions.assertTrue(AbstractResourceRepository.selectorMatchesLabel("a", "a", "c"));
        Assertions.assertTrue(AbstractResourceRepository.selectorMatchesLabel("a", "a", null));
        Assertions.assertFalse(AbstractResourceRepository.selectorMatchesLabel("a", "b", "c"));
        Assertions.assertFalse(AbstractResourceRepository.selectorMatchesLabel("a", "b", null));
    }

    @Test
    public void selectorsMatchLabels() {
        Assertions.assertTrue(AbstractResourceRepository.selectorsMatchLabels(
                new ResourceSelectors(List.of("a==b")), Map.of("a", "b", "b", "c"))
        );
        Assertions.assertTrue(AbstractResourceRepository.selectorsMatchLabels(
                new ResourceSelectors(List.of("a==b,  b == c")), Map.of("a", "b", "b", "c"))
        );
        Assertions.assertTrue(AbstractResourceRepository.selectorsMatchLabels(
                new ResourceSelectors(List.of("a, b")), Map.of("a", "b", "b", "c"))
        );
        Assertions.assertTrue(AbstractResourceRepository.selectorsMatchLabels(
                new ResourceSelectors(List.of("a")), Map.of("a", "b", "b", "c"))
        );
        Assertions.assertTrue(AbstractResourceRepository.selectorsMatchLabels(
                new ResourceSelectors(List.of("!c")), Map.of("a", "b", "b", "c"))
        );

        Assertions.assertTrue(AbstractResourceRepository.selectorsMatchLabels(
                new ResourceSelectors(List.of("a!=c")), Map.of("a", "b", "b", "c"))
        );
        Assertions.assertTrue(AbstractResourceRepository.selectorsMatchLabels(
                new ResourceSelectors(List.of("a!=c,  b != a")), Map.of("a", "b", "b", "c"))
        );
        Assertions.assertFalse(AbstractResourceRepository.selectorsMatchLabels(
                new ResourceSelectors(List.of("a!=b")), Map.of("a", "b", "b", "c"))
        );
        Assertions.assertFalse(AbstractResourceRepository.selectorsMatchLabels(
                new ResourceSelectors(List.of("a==c")), Map.of("a", "b", "b", "c"))
        );
        Assertions.assertFalse(AbstractResourceRepository.selectorsMatchLabels(
                new ResourceSelectors(List.of("a==c,  b == c")), Map.of("a", "b", "b", "c"))
        );
        Assertions.assertFalse(AbstractResourceRepository.selectorsMatchLabels(
                new ResourceSelectors(List.of("a, c")), Map.of("a", "b", "b", "c"))
        );
        Assertions.assertFalse(AbstractResourceRepository.selectorsMatchLabels(
                new ResourceSelectors(List.of("c")), Map.of("a", "b", "b", "c"))
        );
        Assertions.assertFalse(AbstractResourceRepository.selectorsMatchLabels(
                new ResourceSelectors(List.of("!a")), Map.of("a", "b", "b", "c"))
        );
        Assertions.assertFalse(AbstractResourceRepository.selectorsMatchLabels(
                new ResourceSelectors(List.of("!b")), Map.of("a", "b", "b", "c"))
        );
        Assertions.assertFalse(AbstractResourceRepository.selectorsMatchLabels(
                new ResourceSelectors(List.of("!a,!b,c")), Map.of("a", "b", "b", "c"))
        );
    }
}
