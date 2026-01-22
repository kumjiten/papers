package org.coderush;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Comprehensive tests for PrefixCompression
 */
public class PrefixCompressionTest {
    
    @Test
    void testExtractCommonPrefix() {
        byte[] key1 = "user/alice/profile".getBytes();
        byte[] key2 = "user/alice/settings".getBytes();
        
        byte[] prefix = PrefixCompression.extractCommonPrefix(key1, key2);
        
        assertNotNull(prefix, "Prefix should not be null");
        assertArrayEquals("user/alice/".getBytes(), prefix, "Should extract common prefix");
    }
    
    @Test
    void testNoCommonPrefix() {
        byte[] key1 = "apple".getBytes();
        byte[] key2 = "banana".getBytes();
        
        byte[] prefix = PrefixCompression.extractCommonPrefix(key1, key2);
        
        assertEquals(0, prefix.length, "Should have no common prefix");
    }
    
    @Test
    void testIdenticalKeys() {
        byte[] key1 = "test".getBytes();
        byte[] key2 = "test".getBytes();
        
        byte[] prefix = PrefixCompression.extractCommonPrefix(key1, key2);
        
        assertArrayEquals(key1, prefix, "Identical keys should have full prefix");
    }
    
    @Test
    void testOneKeyPrefixOfOther() {
        byte[] key1 = "user".getBytes();
        byte[] key2 = "user/alice".getBytes();
        
        byte[] prefix = PrefixCompression.extractCommonPrefix(key1, key2);
        
        assertArrayEquals("user".getBytes(), prefix, "Shorter key should be prefix");
    }
    
    @Test
    void testRemovePrefix() {
        byte[] key = "user/alice/profile".getBytes();
        byte[] prefix = "user/alice/".getBytes();
        
        byte[] suffix = PrefixCompression.removePrefix(key, prefix);
        
        assertArrayEquals("profile".getBytes(), suffix, "Should extract suffix");
    }
    
    @Test
    void testRemovePrefixNoMatch() {
        byte[] key = "apple".getBytes();
        byte[] prefix = "banana".getBytes();
        
        byte[] result = PrefixCompression.removePrefix(key, prefix);
        
        assertArrayEquals(key, result, "Should return original key if prefix doesn't match");
    }
    
    @Test
    void testRemoveEmptyPrefix() {
        byte[] key = "test".getBytes();
        byte[] prefix = new byte[0];
        
        byte[] result = PrefixCompression.removePrefix(key, prefix);
        
        assertArrayEquals(key, result, "Empty prefix should return original key");
    }
    
    @Test
    void testAddPrefix() {
        byte[] suffix = "profile".getBytes();
        byte[] prefix = "user/alice/".getBytes();
        
        byte[] fullKey = PrefixCompression.addPrefix(suffix, prefix);
        
        assertArrayEquals("user/alice/profile".getBytes(), fullKey, "Should reconstruct full key");
    }
    
    @Test
    void testAddEmptyPrefix() {
        byte[] suffix = "test".getBytes();
        byte[] prefix = new byte[0];
        
        byte[] result = PrefixCompression.addPrefix(suffix, prefix);
        
        assertArrayEquals(suffix, result, "Empty prefix should return suffix");
    }
    
    @Test
    void testAddPrefixToEmpty() {
        byte[] suffix = new byte[0];
        byte[] prefix = "test/".getBytes();
        
        byte[] result = PrefixCompression.addPrefix(suffix, prefix);
        
        assertArrayEquals(prefix, result, "Empty suffix should return prefix");
    }
    
    @Test
    void testCalculateSpaceSavings() {
        byte[] prefix = "user/alice/".getBytes();
        int keyCount = 10;
        
        int savings = PrefixCompression.calculateSavings(prefix, keyCount);
        
        // Savings = (prefix.length * recordCount) - prefix.length
        int expectedSavings = (prefix.length * keyCount) - prefix.length;
        assertEquals(expectedSavings, savings, "Should calculate correct space savings");
    }
    
    @Test
    void testCalculateSavingsEmptyPrefix() {
        byte[] prefix = new byte[0];
        int keyCount = 10;
        
        int savings = PrefixCompression.calculateSavings(prefix, keyCount);
        
        assertEquals(0, savings, "Empty prefix should have zero savings");
    }
    
    @Test
    void testCalculateSavingsZeroKeys() {
        byte[] prefix = "test/".getBytes();
        int keyCount = 0;
        
        int savings = PrefixCompression.calculateSavings(prefix, keyCount);
        
        assertTrue(savings <= 0, "Zero keys should have zero or negative savings");
    }
    
    @Test
    void testRoundTripCompression() {
        byte[] originalKey = "user/alice/documents/report.pdf".getBytes();
        byte[] prefix = "user/alice/".getBytes();
        
        // Compress
        byte[] suffix = PrefixCompression.removePrefix(originalKey, prefix);
        
        // Decompress
        byte[] reconstructed = PrefixCompression.addPrefix(suffix, prefix);
        
        assertArrayEquals(originalKey, reconstructed, "Round trip should preserve key");
    }
    
    @Test
    void testMultipleKeysWithSamePrefix() {
        String[] keys = {
            "user/alice/profile",
            "user/alice/settings",
            "user/alice/documents"
        };
        
        byte[] key1 = keys[0].getBytes();
        byte[] key2 = keys[1].getBytes();
        byte[] prefix = PrefixCompression.extractCommonPrefix(key1, key2);
        
        // All keys should have this prefix
        for (String key : keys) {
            byte[] keyBytes = key.getBytes();
            byte[] suffix = PrefixCompression.removePrefix(keyBytes, prefix);
            assertTrue(suffix.length < keyBytes.length, 
                      "Suffix should be shorter than original for key: " + key);
            
            byte[] reconstructed = PrefixCompression.addPrefix(suffix, prefix);
            assertArrayEquals(keyBytes, reconstructed,
                            "Should reconstruct original key: " + key);
        }
    }
    
    @Test
    void testLongPrefix() {
        byte[] key1 = "very/long/path/to/some/resource/item1".getBytes();
        byte[] key2 = "very/long/path/to/some/resource/item2".getBytes();
        
        byte[] prefix = PrefixCompression.extractCommonPrefix(key1, key2);
        
        assertTrue(prefix.length > 20, "Should extract long prefix");
        
        int savings = PrefixCompression.calculateSavings(prefix, 100);
        assertTrue(savings > 2000, "Long prefix should save significant space");
    }
    
    @Test
    void testBinaryKeys() {
        // Test with binary data (not text)
        byte[] key1 = {0x00, 0x01, 0x02, 0x03, 0x04, 0x05};
        byte[] key2 = {0x00, 0x01, 0x02, 0x10, 0x11, 0x12};
        
        byte[] prefix = PrefixCompression.extractCommonPrefix(key1, key2);
        
        assertArrayEquals(new byte[]{0x00, 0x01, 0x02}, prefix, 
                         "Should extract binary prefix");
    }
    
    @Test
    void testSingleByteKeys() {
        byte[] key1 = {0x01};
        byte[] key2 = {0x01};
        
        byte[] prefix = PrefixCompression.extractCommonPrefix(key1, key2);
        
        assertArrayEquals(key1, prefix, "Single byte identical keys should match");
    }
    
    @Test
    void testEmptyKeys() {
        byte[] key1 = new byte[0];
        byte[] key2 = new byte[0];
        
        byte[] prefix = PrefixCompression.extractCommonPrefix(key1, key2);
        
        assertEquals(0, prefix.length, "Empty keys should have empty prefix");
    }
}
