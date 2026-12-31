---
id: STD-003
type: standard
title: Java code conventions
status: approved
owner: smari
created: 2026-12-15
lens: architecture-standards
links:
  decisions: [ADR-001]
  designs: [ARCH-001, DES-001, DES-002, DES-003, DES-004, DES-005, DES-006, DES-007, DES-008, DES-009, DES-010, DES-011, DES-012, DES-013]
  changes: [CR-001, CR-002, CR-007, CR-008, CR-010, CR-013]
---

## Rule

Java code in Artemis follows the conventions the storage and node modules already use. Where the existing code is not uniform, the rule says which form new code uses.

1. **Value types are immutable.** Fields are `final`. Arrays and collections are copied on the way in, and copied or returned unmodifiable on the way out (`clone()`, `Map.copyOf`), as in `Key`, `Vector` and `VectorRecord`.
2. **Invariants are checked at construction.** Classes do it in a private constructor behind a static `of(...)` factory (`Key`, `Vector`); records do it in the compact constructor (`VectorRecord`).
3. **Bad values throw `IllegalArgumentException` with the value and the limit** in the message: `key is 1500 bytes, max is 1024`, `component 3 is not finite: NaN`. A null argument throws `NullPointerException`; new code names the parameter through `Objects.requireNonNull(value, "name")`, as `VectorRecord` does.
4. **I/O failures are checked exceptions.** Operations that touch disk or the network declare `IOException`, as every `StorageEngine` method does. Bytes that cannot be decoded throw `CorruptRecordException` or another `IOException` subclass, never an unchecked exception.
5. **Resources are closed by the caller.** A type that holds files, memory or locks implements `AutoCloseable` and narrows `close()` to the exceptions it can throw (`CloseableIterator` throws none, `StorageEngine` throws `IOException`). Callers use try-with-resources.
6. **Interfaces and entry points state their contract in Javadoc.** What each operation guarantees, as in `StorageEngine` and `CloseableIterator`, and what it throws, as in `RecordCodec.decode`; not how it works inside. New code also states what each operation rejects.
7. **Configuration binds through records.** Each group of settings is a `@ConfigurationProperties("artemis.<group>")` record in the module that ARCH-001 assigns the group to, with `@Bindable(defaultValue = ...)` defaults, as in `StorageConfiguration`.
8. **Packages follow modules.** Code for a module lives in `io.artemis.<module>` (`io.artemis.storage`, `io.artemis.node`).
9. **Tests are JUnit 5, one class per subject.** The test class is `<Subject>Test`, where the subject is the class or module under test (`KeyTest`, `NodeTest`). Each method name states the behavior it checks (`ordersBytesAsUnsigned`). Once a test specification covers the subject, each test cites its case and criterion in a comment: `// TST-001 U-3, REQ-002 AC4`.

## Why

These conventions are already in `Key`, `Vector`, `VectorRecord`, `CloseableIterator`, `StorageEngine`, `RecordCodec`, `StorageConfiguration` and their tests. Existing code does not yet follow every part: `Key.of` and `Vector.of` rely on implicit null checks (rule 3); the messages `key must not be empty` and `vector must have at least one dimension` give no limit (rule 3); the `RecordCodec` stub throws an unchecked `UnsupportedOperationException` (rule 4); no test cites a case yet (rule 9). New code follows the rules; existing code is brought in line when a CR touches it. Writing them down lets a reviewer check new code against them and keeps code written by different agents and sessions consistent.

## Examples

Follows the rule:

```java
public static Vector of(float... values) {
    return new Vector(values.clone());   // copy in; constructor rejects empty and non-finite values
}
```

Breaks the rule:

```java
public Vector(float[] values) {
    this.values = values;                // caller can mutate the vector after construction
}
```

No tool checks these yet; the `architecture-standards` lens checks them in review.
