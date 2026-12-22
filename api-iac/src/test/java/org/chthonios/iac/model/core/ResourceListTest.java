package org.chthonios.iac.model.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResourceListTest {

    private static final int LIMIT = 2;

    @Test
    void addingTheLastPageEndsTheList() {
        var list = page(0, 3);
        assertTrue(list.getMetadata().isContinue());

        list.add(page(LIMIT, 3));

        assertFalse(list.getMetadata().isContinue());
        assertEquals(3, list.getMetadata().getSize());
        assertEquals(3, list.getMetadata().getCount());
        assertEquals(3, list.getSpec().getItems().size());
    }

    @Test
    void addingAMiddlePageLeavesMoreToRead() {
        var list = page(0, 5);

        list.add(page(LIMIT, 5));
        assertTrue(list.getMetadata().isContinue());

        list.add(page(LIMIT * 2, 5));
        assertFalse(list.getMetadata().isContinue());
        assertEquals(5, list.getSpec().getItems().size());
    }

    /** A page of at most LIMIT resources from a result of {@code count}, as the repository returns it. */
    private static ResourceList page(int offset, int count) {
        List<Resource> items = new ArrayList<>();
        for (int i = offset; i < Math.min(offset + LIMIT, count); i++) items.add(new Resource());
        var spec = new ResourceListSpec();
        spec.setItems(items);
        return new ResourceList(new ResultListMetadata(items.size(), offset, count), spec);
    }
}
