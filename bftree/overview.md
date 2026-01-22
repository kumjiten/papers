# BF-Tree Implementation Overview

Only for learning purpose.

---

## Table of Contents

1. [Overall Architecture](#1-overall-architecture)
2. [Data Flow - Read Operation](#2-data-flow---read-operation)
3. [Data Flow - Write Operation](#3-data-flow---write-operation)
4. [ContiguousCircularBuffer - 3 Region Policy](#4-contiguouscircularbuffer---3-region-policy)
5. [Page Structure with Compression](#5-page-structure-with-compression)
6. [Page Serialization Format](#6-page-serialization-format)
7. [Page Merge Operation](#7-page-merge-operation)
8. [Complete System Flow](#8-complete-system-flow)
9. [Class Relationships](#9-class-relationships)
10. [Feature Summary](#10-feature-summary)

---

## 1. Overall Architecture

```mermaid
graph TB
    subgraph "BF-Tree Architecture"
        BfTree[BfTree<br/>Main API]
        
        subgraph "Buffer Management"
            CBP[CircularBufferPool<br/>Fast in-memory buffer]
            PBP[PersistentBufferPool<br/>Persistent storage]
            CCB[ContiguousCircularBuffer<br/>3-region policy]
        end
        
        subgraph "Page Management"
            MP[MiniPage<br/>In-memory page]
            PS[PageSerializer<br/>Disk I/O]
            PM[PageMerger<br/>Space optimization]
            PC[PrefixCompression<br/>Key compression]
        end
        
        subgraph "Storage Layer"
            DIO[DiskIOManager<br/>Async I/O]
            MT[MappingTable<br/>Page mapping]
        end
        
        BfTree --> CBP
        BfTree --> PBP
        CBP --> CCB
        PBP --> PS
        MP --> PC
        MP --> PM
        PS --> DIO
        PS --> MT
    end
    
    style BfTree fill:#e1f5ff
    style CBP fill:#fff4e1
    style PBP fill:#fff4e1
    style CCB fill:#e8f5e9
    style MP fill:#f3e5f5
    style PS fill:#f3e5f5
    style PM fill:#f3e5f5
    style PC fill:#e8f5e9
```

### Architecture Components:

- **BfTree**: Main API exposing get/put/scan/delete operations
- **Buffer Management**: Handles in-memory caching with sophisticated eviction
- **Page Management**: Manages page lifecycle, compression, and optimization
- **Storage Layer**: Handles persistent storage with async I/O

---

## 2. Data Flow - Read Operation

```mermaid
sequenceDiagram
    participant User
    participant BfTree
    participant CBP as CircularBufferPool
    participant CCB as ContiguousCircularBuffer
    participant PBP as PersistentBufferPool
    participant Disk
    
    User->>BfTree: get(key)
    BfTree->>CBP: lookup(key)
    
    alt Key in Memory
        CBP->>CCB: findInRegions()
        CCB-->>CBP: MiniPage found
        CBP-->>BfTree: Return value
    else Key on Disk
        CBP->>PBP: fetchPage(pageId)
        PBP->>Disk: Read page
        Disk-->>PBP: Page data
        PBP->>CBP: Cache page
        CBP->>CCB: Store in buffer
        CCB-->>CBP: Cached
        CBP-->>BfTree: Return value
    end
    
    BfTree-->>User: value
```

### Read Path Optimization:

1. **Memory-first lookup**: Check CircularBufferPool first
2. **3-region search**: In-place → Copy-on-access → Evictable
3. **Disk fallback**: Only read from disk if not in memory
4. **Smart caching**: Promote frequently accessed pages to in-place region

---

## 3. Data Flow - Write Operation

```mermaid
sequenceDiagram
    participant User
    participant BfTree
    participant MP as MiniPage
    participant PC as PrefixCompression
    participant CBP as CircularBufferPool
    participant PS as PageSerializer
    participant Disk
    
    User->>BfTree: put(key, value)
    BfTree->>MP: insert(key, value)
    
    alt Page has space
        MP->>PC: Check if compression needed
        PC-->>MP: Compressed keys
        MP-->>BfTree: Success
    else Page full
        BfTree->>BfTree: Split page
        BfTree->>MP: insert to new page
    end
    
    BfTree->>CBP: Mark page dirty
    
    Note over BfTree,Disk: Async flush later
    
    CBP->>PS: serialize(page)
    PS->>Disk: Write to disk
    Disk-->>PS: Written
    PS-->>CBP: Flushed
    CBP-->>BfTree: Complete
```

### Write Path Features:

1. **In-memory writes**: Fast writes to memory buffer
2. **Prefix compression**: Automatic key compression when beneficial
3. **Page splitting**: Automatic when page becomes full
4. **Async persistence**: Writes batched and flushed asynchronously

---

## 4. ContiguousCircularBuffer - 3 Region Policy

```mermaid
graph LR
    subgraph "Memory Layout"
        subgraph "In-Place Region"
            IP1[Page 1]
            IP2[Page 2]
            IP3[Page 3]
        end
        
        subgraph "Copy-on-Access Region"
            CA1[Page 4]
            CA2[Page 5]
        end
        
        subgraph "Evictable Region"
            EV1[Page 6]
            EV2[Page 7]
            EV3[Page 8]
        end
    end
    
    IP1 --> CA1
    CA1 --> EV1
    EV1 -.evict.-> IP1
    
    style IP1 fill:#4CAF50
    style IP2 fill:#4CAF50
    style IP3 fill:#4CAF50
    style CA1 fill:#FFC107
    style CA2 fill:#FFC107
    style EV1 fill:#F44336
    style EV2 fill:#F44336
    style EV3 fill:#F44336
```

### Region Characteristics:

- **In-Place Region (Green)**: 
  - Hot pages accessed in-place
  - Zero-copy reads
  - Highest priority
  
- **Copy-on-Access Region (Yellow)**:
  - Warm pages copied on access
  - Can be promoted to in-place
  - Medium priority
  
- **Evictable Region (Red)**:
  - Cold pages eligible for eviction
  - Written to disk before eviction
  - Lowest priority

---

## 5. Page Structure with Compression

```mermaid
graph TB
    subgraph "MiniPage Structure"
        NM[NodeMeta<br/>12 bytes]
        PREFIX[Prefix<br/>Common key prefix]
        FK0[Fence Key Low<br/>Index 0]
        FK1[Fence Key High<br/>Index 1]
        
        subgraph "Data Records"
            R1[Record 1<br/>key1_suffix + value]
            R2[Record 2<br/>key2_suffix + value]
            R3[Record 3<br/>key3_suffix + value]
        end
    end
    
    NM --> PREFIX
    PREFIX --> FK0
    PREFIX --> FK1
    FK0 --> R1
    R1 --> R2
    R2 --> R3
    
    style NM fill:#e3f2fd
    style PREFIX fill:#fff9c4
    style FK0 fill:#f3e5f5
    style FK1 fill:#f3e5f5
    style R1 fill:#e8f5e9
    style R2 fill:#e8f5e9
    style R3 fill:#e8f5e9
```

### Page Layout:

1. **NodeMeta** (12 bytes): Page metadata (ID, type, size)
2. **Prefix**: Common prefix shared by all keys in page
3. **Fence Keys**: Low and high keys defining page boundaries
4. **Data Records**: Actual key-value pairs with compressed keys

### Compression Benefits:

- **Example**: Keys `user/alice/profile`, `user/alice/settings`, `user/alice/documents`
- **Prefix**: `user/alice/` (11 bytes)
- **Stored**: `profile`, `settings`, `documents` (suffixes only)
- **Savings**: 33 bytes (3 keys × 11 bytes prefix - 11 bytes stored prefix)

---

## 6. Page Serialization Format

```mermaid
graph LR
    subgraph "Disk Format"
        A[NodeMeta<br/>12 bytes]
        B[Prefix Len<br/>2 bytes]
        C[Prefix Data<br/>variable]
        D[Record Count<br/>2 bytes]
        
        subgraph "Records"
            E1[Key Len]
            E2[Key Data]
            E3[Val Len]
            E4[Val Data]
            E5[Type<br/>1 byte]
        end
        
        F[...]
    end
    
    A --> B
    B --> C
    C --> D
    D --> E1
    E1 --> E2
    E2 --> E3
    E3 --> E4
    E4 --> E5
    E5 --> F
    
    style A fill:#bbdefb
    style B fill:#c8e6c9
    style C fill:#c8e6c9
    style D fill:#fff9c4
    style E1 fill:#ffccbc
    style E2 fill:#ffccbc
    style E3 fill:#ffccbc
    style E4 fill:#ffccbc
    style E5 fill:#ffccbc
```

### Serialization Format:

1. **Header**:
   - NodeMeta (12 bytes)
   - Prefix length (2 bytes)
   - Prefix data (variable)
   - Record count (2 bytes)

2. **Per Record**:
   - Key length (2 bytes)
   - Key data (variable)
   - Value length (2 bytes)
   - Value data (variable)
   - Record type (1 byte): INSERT, CACHE, TOMBSTONE, or PHANTOM

3. **Features**:
   - Binary-safe (handles any byte values)
   - Compact (length-prefixed, no delimiters)
   - Efficient (single contiguous read/write)

---

## 7. Page Merge Operation

```mermaid
graph TB
    subgraph "Before Merge"
        P1[Page 1<br/>30% full<br/>Records: A, B]
        P2[Page 2<br/>25% full<br/>Records: C, D]
    end
    
    subgraph "Merge Decision"
        PM[PageMerger<br/>shouldMerge?]
        CHECK{Combined < MAX?}
    end
    
    subgraph "After Merge"
        P3[Merged Page<br/>55% full<br/>Records: A, B, C, D]
        SAVED[Space Saved<br/>One page freed]
    end
    
    P1 --> PM
    P2 --> PM
    PM --> CHECK
    CHECK -->|Yes| P3
    CHECK -->|No| KEEP[Keep separate]
    P3 --> SAVED
    
    style P1 fill:#ffebee
    style P2 fill:#ffebee
    style P3 fill:#e8f5e9
    style SAVED fill:#c8e6c9
    style PM fill:#fff9c4
```

### Merge Strategy:

1. **Detection**: Identify pages with low utilization (< 50%)
2. **Evaluation**: Check if merging would create valid page
3. **Execution**: 
   - Combine records from both pages
   - Skip tombstones (deleted records)
   - Create new merged page
4. **Benefit**: Free one page, reduce fragmentation

### Merge Conditions:

- Source page utilization < 50%
- Combined size ≤ max page size (4096 bytes)
- Adjacent or compatible pages

---

## 8. Complete System Flow

```mermaid
graph TB
    subgraph "Application Layer"
        APP[Application Code]
    end
    
    subgraph "BF-Tree API"
        API[BfTree API<br/>get/put/scan]
    end
    
    subgraph "Memory Management"
        direction LR
        CBP[CircularBufferPool<br/>NEW]
        CCB[ContiguousCircularBuffer<br/>NEW<br/>3-region policy]
        PBP[PersistentBufferPool]
    end
    
    subgraph "Page Operations"
        direction LR
        MP[MiniPage]
        PC[PrefixCompression<br/>NEW]
        PM[PageMerger<br/>NEW]
    end
    
    subgraph "Persistence"
        direction LR
        PS[PageSerializer<br/>NEW]
        DIO[DiskIOManager]
        MT[MappingTable]
    end
    
    subgraph "Storage"
        DISK[(Disk Storage)]
    end
    
    APP --> API
    API --> CBP
    API --> PBP
    CBP --> CCB
    CBP --> MP
    MP --> PC
    MP --> PM
    PBP --> PS
    PS --> DIO
    PS --> MT
    DIO --> DISK
    MT --> DISK
    
    style API fill:#e1f5ff
    style CBP fill:#fff4e1
    style CCB fill:#e8f5e9
    style PC fill:#e8f5e9
    style PM fill:#e8f5e9
    style PS fill:#e8f5e9
    style DISK fill:#f3e5f5
```

### System Layers:

1. **Application Layer**: User code using BF-Tree
2. **API Layer**: Public interface (get, put, scan, delete)
3. **Memory Management**: Buffer pools and eviction
4. **Page Operations**: Compression, merging, splitting
5. **Persistence**: Serialization and disk I/O
6. **Storage**: Physical disk storage

---

## 9. Class Relationships

```mermaid
classDiagram
    class BfTree {
        +get(key) value
        +put(key, value)
        +scan(start, end) Iterator
        +delete(key)
    }
    
    class CircularBufferPool {
        +allocate(size) ByteBuffer
        +evict() void
        +getStats() Stats
        -inPlaceRegion
        -copyOnAccessRegion
        -evictableRegion
    }
    
    class ContiguousCircularBuffer {
        +read(offset, size) ByteBuffer
        +write(offset, data) void
        +getUtilization() double
        -buffer: ByteBuffer
        -regions: 3
    }
    
    class MiniPage {
        +insert(key, value, type) boolean
        +get(key) value
        +getRecordAt(index) Record
        -records: List~Record~
        -prefix: byte[]
    }
    
    class PrefixCompression {
        +extractCommonPrefix(k1, k2) byte[]
        +removePrefix(key, prefix) byte[]
        +addPrefix(suffix, prefix) byte[]
        +calculateSavings(prefix, count) int
    }
    
    class PageSerializer {
        +serialize(page, file, offset) void
        +deserialize(id, file, offset, size) MiniPage
        +calculateSerializedSize(page) int
    }
    
    class PageMerger {
        +shouldMerge(page) boolean
        +merge(left, right) MiniPage
        +calculateSavings(left, right) int
    }
    
    BfTree --> CircularBufferPool
    BfTree --> MiniPage
    CircularBufferPool --> ContiguousCircularBuffer
    MiniPage --> PrefixCompression
    MiniPage --> PageMerger
    PageSerializer --> MiniPage
```

---

## 10. Feature Summary

```mermaid
mindmap
  root((BF-Tree<br/>Implementation))
    Memory Management
      CircularBufferPool
        Fast allocation
        Eviction policy
      ContiguousCircularBuffer
        3 regions
        In-place access
        Copy-on-access
        Evictable
    Page Compression
      PrefixCompression
        Extract common prefix
        Remove/add prefix
        Space savings
      Reduced memory
      Increased fanout
    Page Persistence
      PageSerializer
        Serialize to disk
        Deserialize from disk
        Size calculation
      Binary format
      Efficient I/O
    Space Optimization
      PageMerger
        Merge underfull pages
        Calculate savings
        Decision logic
      Reduced fragmentation
      Better utilization
```


---

## Core Components

### 1. BfTree - Main API

**Purpose**: Primary interface for BF-Tree operations

**Key Operations**:
```java
byte[] get(byte[] key)           // Point lookup
void put(byte[] key, byte[] val) // Insert/update
void delete(byte[] key)          // Delete operation
Iterator scan(byte[] start, byte[] end) // Range scan
```

**Features**:
- Thread-safe operations
- Efficient point lookups
- Cross-page range scans
- Update-intensive optimizations

### 2. MiniPage - In-Memory Page Structure

**Purpose**: Represents a single page in memory with optimized layout

**Key Features**:
- Sorted key-value storage
- Fence keys for range bounds
- Prefix compression support
- Metadata tracking (dirty flags, page ID)
- Record type tracking (INSERT, CACHE, TOMBSTONE, PHANTOM)

**Operations**:
```java
boolean insert(byte[] key, byte[] value, RecordType type)
byte[] get(byte[] key)
Record getRecordAt(int index)
void setFenceKeys(byte[] low, byte[] high)
```

### 3. CircularBufferPool - Memory Management

**Purpose**: High-performance memory buffer pool with eviction

**Key Features**:
- Fast buffer allocation
- 3-region eviction policy
- Contiguous memory layout
- Statistics tracking
- Dirty page management

**Regions**:
- **In-Place**: Hot pages, zero-copy access
- **Copy-on-Access**: Warm pages, copied when accessed
- **Evictable**: Cold pages, eligible for eviction

### 4. PersistentBufferPool - Disk Integration

**Purpose**: Bridges memory and persistent storage

**Key Features**:
- Page caching strategy
- Dirty page tracking
- Async write-back
- Integration with DiskIOManager
- Page mapping management

### 5. ContiguousCircularBuffer - Buffer Implementation

**Purpose**: True contiguous memory allocation with region-based eviction

**Key Features**:
- Single contiguous ByteBuffer
- 3-region layout for optimal cache behavior
- Zero-copy reads for hot data
- Automatic page promotion/demotion
- Utilization tracking

### 6. PrefixCompression - Space Optimization

**Purpose**: Reduces memory footprint via common prefix extraction

**Key Features**:
- Extract common prefix from multiple keys
- Remove/add prefix operations
- Space savings calculation
- Binary-safe operations

**Example**:
```
Original: ["/user/alice/profile", "/user/alice/settings"]
Prefix: "/user/alice/"
Stored: ["profile", "settings"]
```

### 7. PageSerializer - Persistence Layer

**Purpose**: Efficient binary serialization for disk storage

**Format**:
```
[NodeMeta][PrefixLen][Prefix][RecordCount][Records...]
```

**Key Features**:
- Binary-safe format
- Compact encoding
- All record types supported
- Checkpointing capability

### 8. PageMerger - Space Reclamation

**Purpose**: Merges underfull pages to reduce fragmentation

**Strategy**:
- Identifies pages < 50% full
- Validates merge feasibility
- Removes tombstones during merge
- Calculates space savings

### 9. DiskIOManager - Async I/O

**Purpose**: Manages asynchronous disk operations

**Key Features**:
- Async read/write operations
- I/O queue management
- Completion tracking
- Statistics collection

### 10. MappingTable - Page Addressing

**Purpose**: Maps logical page IDs to physical disk locations

**Key Features**:
- Page ID to offset mapping
- Metadata persistence
- Fast lookup
- Atomic updates

### 11. NodeMeta & KVMetadata - Metadata Management

**NodeMeta**: Page-level metadata (12 bytes)
- Page ID
- Node type (leaf/inner)
- Size information

**KVMetadata**: Key-value pair metadata (8 bytes)
- Key offset and length
- Value offset and length
- Record type

### 12. RecordType - Data Classification

**Types**:
- **INSERT**: New or updated data (dirty, exists)
- **CACHE**: Cached from disk (clean, exists)
- **TOMBSTONE**: Deleted marker (dirty, not exists)
- **PHANTOM**: Placeholder (clean, not exists)

### 13. InnerNode - Tree Navigation

**Purpose**: Internal B-Tree nodes for navigation

**Key Features**:
- Child pointers
- Separator keys
- Fanout optimization
- Split/merge operations

### 14. Record - Data Container

**Purpose**: Represents a single key-value pair

**Fields**:
```java
byte[] key
byte[] value
RecordType type
```

---

## Performance Characteristics

### Time Complexity:

| Operation | Best Case | Average Case | Worst Case |
|-----------|-----------|--------------|------------|
| Get (memory) | O(1) | O(log n) | O(log n) |
| Get (disk) | - | O(log n + I/O) | O(log n + I/O) |
| Put | O(1) | O(log n) | O(log n + split) |
| Scan | O(k) | O(k + log n) | O(k + I/O) |
| Merge | - | O(n + m) | O(n + m) |

Where:
- n = number of keys in tree
- k = number of keys in range
- I/O = disk I/O time

### Space Complexity:

| Component | Space Usage |
|-----------|-------------|
| CircularBuffer | O(buffer size) |
| MiniPage | O(page size) |
| Prefix | O(prefix length) |
| Records | O(total key + value size) |

### Optimizations:

1. **Memory Access**:
   - In-place access for hot data (zero-copy)
   - 3-region policy minimizes unnecessary copies
   - Contiguous buffer improves cache locality

2. **Disk I/O**:
   - Batched writes (async flush)
   - Efficient serialization format
   - Minimal metadata overhead

3. **Space Usage**:
   - Prefix compression (up to 50% savings)
   - Page merging reduces fragmentation
   - Tombstone removal during merge

---



## Future Enhancements

Possible improvements:

1. **Adaptive Compression**: Choose compression strategy based on key distribution
2. **Parallel Merge**: Merge multiple pages concurrently
3. **Smart Prefetching**: Predict and prefetch pages based on access patterns
4. **Compression Algorithms**: Support different compression algorithms (LZ4, Snappy)
5. **NUMA Awareness**: Optimize for NUMA architectures
6. **Write-Ahead Logging**: Add WAL for crash recovery

---





