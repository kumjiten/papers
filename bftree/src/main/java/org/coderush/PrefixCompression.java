package org.coderush;

import java.util.Arrays;

/**
 * Prefix compression utilities for reducing memory footprint in B-Tree pages.
 * 
 * WHY: In real-world applications, keys often share common prefixes (e.g., file paths,
 * URLs, hierarchical data). Storing the full key in each record wastes space and reduces
 * the number of keys that fit in a page (fanout). Lower fanout means taller trees and
 * more I/O operations.
 * 
 * HOW: Extract the longest common prefix shared by all keys in a page (typically from
 * fence keys). Store this prefix once at the page level, then store only the suffixes
 * for each key. On lookup, prepend the prefix to reconstruct the full key.
 * 
 * EXAMPLE:
 *   Original keys: ["/usr/local/bin/gcc", "/usr/local/bin/g++", "/usr/local/bin/ld"]
 *   Common prefix: "/usr/local/bin/"
 *   Stored suffixes: ["gcc", "g++", "ld"]
 *   Space saved: 15 bytes * 3 keys - 15 bytes = 30 bytes (40% reduction)
 * 
 * TRADE-OFFS:
 * - Pro: Significant space savings (up to 50% for similar keys)
 * - Pro: Higher fanout = shorter tree = fewer I/Os
 * - Pro: Faster key comparisons (comparing shorter suffixes)
 * - Con: Extra prefix prepend/remove operations on access
 * - Con: Only effective when keys share common prefixes
 * 
 * WHEN TO USE:
 * - Apply when calculateSavings() shows positive benefit
 * - Most effective with hierarchical keys (paths, URLs, IDs with common prefixes)
 * - Less effective with random/uniformly distributed keys
 */
public class PrefixCompression {
    
    /**
     * Extract common prefix from two keys (typically fence keys)
     */
    public static byte[] extractCommonPrefix(byte[] key1, byte[] key2) {
        if (key1 == null || key2 == null) {
            return new byte[0];
        }
        
        int minLen = Math.min(key1.length, key2.length);
        int prefixLen = 0;
        
        for (int i = 0; i < minLen; i++) {
            if (key1[i] == key2[i]) {
                prefixLen++;
            } else {
                break;
            }
        }
        
        return Arrays.copyOf(key1, prefixLen);
    }
    
    /**
     * Remove prefix from key to get suffix
     */
    public static byte[] removePrefix(byte[] key, byte[] prefix) {
        if (prefix == null || prefix.length == 0) {
            return key;
        }
        
        if (key.length < prefix.length) {
            return key; // Prefix longer than key, return original
        }
        
        // Check if key actually starts with prefix
        if (!hasPrefix(key, prefix)) {
            return key; // Prefix doesn't match, return original
        }
        
        return Arrays.copyOfRange(key, prefix.length, key.length);
    }
    
    /**
     * Add prefix to suffix to reconstruct full key
     */
    public static byte[] addPrefix(byte[] suffix, byte[] prefix) {
        if (prefix == null || prefix.length == 0) {
            return suffix;
        }
        
        byte[] fullKey = new byte[prefix.length + suffix.length];
        System.arraycopy(prefix, 0, fullKey, 0, prefix.length);
        System.arraycopy(suffix, 0, fullKey, prefix.length, suffix.length);
        
        return fullKey;
    }
    
    /**
     * Check if key starts with prefix
     */
    public static boolean hasPrefix(byte[] key, byte[] prefix) {
        if (prefix == null || prefix.length == 0) {
            return true;
        }
        
        if (key.length < prefix.length) {
            return false;
        }
        
        for (int i = 0; i < prefix.length; i++) {
            if (key[i] != prefix[i]) {
                return false;
            }
        }
        
        return true;
    }
    
    /**
     * Calculate space saved by using prefix compression
     */
    public static int calculateSavings(byte[] prefix, int recordCount) {
        if (prefix == null) {
            return 0;
        }
        
        // Each record saves prefix.length bytes
        // Minus the cost of storing the prefix once
        return (prefix.length * recordCount) - prefix.length;
    }
}
