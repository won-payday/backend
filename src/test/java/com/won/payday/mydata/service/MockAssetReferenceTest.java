package com.won.payday.mydata.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MockAssetReferenceTest {
    @Test
    void acceptsOnlyLegacyOrAuthenticatedOwnerSyntheticNamespace() {
        assertTrue(MockAssetReader.ref(42,"P01-B001"));
        assertTrue(MockAssetReader.ref(42,"SG42-P01-B001"));
        assertTrue(MockAssetReader.ref(42,"SG42-P04-S-FREE"));
        assertTrue(MockAssetReader.ref(42,"SG42-P05-SEC001"));
        assertTrue(MockAssetReader.ref(42,"SG42-P01-SEC001-NH"));
        assertFalse(MockAssetReader.ref(42,"SG43-P01-B001"));
        assertFalse(MockAssetReader.ref(42,"SG420-P01-B001"));
        assertFalse(MockAssetReader.ref(42,"SG042-P01-B001"));
        assertFalse(MockAssetReader.ref(42,"SG42-P06-B001"));
        assertFalse(MockAssetReader.ref(42,"SG42-P01-B001'"));
        assertFalse(MockAssetReader.ref(42,"SG42-SG42-P01-B001"));
        assertFalse(MockAssetReader.ref(42,"SG42-P01-"+"x".repeat(121)));
        assertFalse(MockAssetReader.ref(42,null));
        assertFalse(MockAssetReader.ref(0,"P01-B001"));
    }
}
