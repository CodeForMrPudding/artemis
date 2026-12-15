---
id: STD-003
type: standard
title: Java code conventions
status: draft
owner: smari
created: 2026-12-15
lens: architecture-standards
links:
  changes: [CR-001]
---

## Rule

Java code in Artemis follows the conventions the storage module already uses:

1. **Value types are immutable.** Fields are `final`. Arrays and collections are copied on the way in and on the way out (`clone()`, `Map.copyOf`). Types with invariants use a private constructor and a static `of(...)` factory, as in `Key` and `Vector`.
2. **Invariants are checked at construction.** A bad value throws `IllegalArgumentException`; a missing value throws `NullPointerException` through `Objects.requireNonNull(value, "name")`. The message names the value and the limit: `key is 1500 bytes, max is 1024`.
3. **I/O failures are checked exceptions.** Operations that touch disk or the network declare `IOException`. Bytes that cannot be decoded throw `CorruptRecordException` or another `IOException` subclass, never an unchecked exception.
4. **Resources are closed by the caller.** A type that holds files, memory or locks implements `AutoCloseable`, narrows `close()` to the exceptions it can throw, and its Javadoc says to use try-with-resources, as in `CloseableIterator`.
5. **Public types state their contract in Javadoc.** What the type or method guarantees, what it rejects and what it throws. Not how it works inside.
6. **Configuration binds through records.** Each module's settings are a `@ConfigurationProperties("artemis.<module>")` record with `@Bindable(defaultValue = ...)` defaults, as in `StorageConfiguration`.
7. **Packages follow modules.** Code for a module lives in `io.artemis.<module>`.
8. **Tests are JUnit 5, one class per production class.** The test class is `<Class>Test`; each method name states the behavior it checks (`ordersBytesAsUnsigned`). Once a test specification covers the class, each test cites its case and criterion in a comment: `// TST-001 U-3, REQ-002 AC4`.

## Why

These conventions are already in `Key`, `Vector`, `VectorRecord`, `CloseableIterator`, `StorageConfiguration` and their tests. Writing them down lets a reviewer check new code against them and keeps code written by different agents and sessions consistent.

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
