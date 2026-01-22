[Bf-Tree: A Modern Read-Write-Optimized Concurrent Larger-Than-Memory Range Index](https://vldb.org/pvldb/vol17/p3442-hao.pdf)
## Overview
Bf-Tree is a novel B-Tree variant that addresses two fundamental problems with traditional B-Trees: high write amplification and inefficient caching. The key innovation is **separating cache pages from disk pages** through a variable-length buffer pool that manages "mini-pages."

## Core Innovation: Mini-Pages
Instead of caching entire 4KB disk pages, Bf-Tree uses **mini-pages** - variable-length in-memory structures that can:
1. **Cache hot records** (record-level caching) - avoiding the waste of caching cold records
2. **Buffer recent updates** - absorbing writes before batch-writing to disk
3. **Cache range gaps** - growing to full page size when needed for efficient scans
4. **Dynamically resize** - starting small (64 bytes) and growing up to 4KB as needed

## Key Technical Components

### 1. Variable-Length Buffer Pool
- Built on a **circular buffer** with three memory regions:
  - 90% in-place-update region (between tail and second-chance addresses)
  - 10% copy-on-access region (for hot mini-page retention)
- Handles allocation, deallocation, eviction, and concurrent access
- Minimizes fragmentation with 8-byte aligned mini-pages

### 2. Architecture
- **Inner nodes**: Pinned in memory with optimistic latch-coupling
- **Leaf pages**: Always on disk (4KB), may have one associated mini-page
- **Mapping table**: Translates page IDs to physical locations (memory/disk)
- **Mini-pages**: In-memory, variable-length, sorted records

### 3. Core Operations
- **Get**: Searches mini-page first (fast path), then reads from disk if needed, with probabilistic caching
- **Insert**: Writes to mini-page, growing it as needed, eventually merging to disk
- **Range Scan**: Can grow mini-pages to full 4KB to cache entire leaf pages
- **Delete/Update**: Implemented as tombstones/new records in mini-pages

## Performance Results
Compared against RocksDB (LSM-Tree), conventional B-Tree, Bδ-Tree, and Leanstore:
- **6× faster** than B-Tree for write operations
- **2.5× faster** than RocksDB for scan operations  
- **2× faster** than both B-Trees and LSM-Trees for point lookups
- Scales well to 32 threads (19.2× scalability)
- Better latency distribution (75% cache hit vs 50% for others)

## Technical Highlights
- Written in **13k lines of Rust** with strong correctness guarantees
- Uses **io_uring** kernel bypass for efficient zero-copy IO
- Supports standard ARIES-style logging and recovery
- Implements prefix compression, look-ahead bytes, and fence keys
- Handles negative searches with "phantom records"

## Key Design Decisions
- 4KB page size (optimal for modern NVMe SSDs)
- 10% copy-on-access region in circular buffer
- 20% promotion rate (balance between recency and frequency)
- Four record types: Insert, Cache, Tombstone, Phantom

## Innovation Significance
Bf-Tree represents a fundamental rethinking of B-Tree design by decoupling memory representation from disk layout. This allows it to be the first index structure to perform well across **all three dimensions**: point lookups, range scans, and writes - something neither traditional B-Trees nor LSM-Trees achieve.

The paper includes comprehensive evaluations on CloudLab with YCSB-like workloads, varying skewness, read/write ratios, cache sizes, and detailed performance analysis.