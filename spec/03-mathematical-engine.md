# Module: Mathematical Engine

Status: **Not yet designed** (stub)

## Purpose
Implements the numerical core of the database: similarity/distance metrics
and the low-level vector arithmetic kernels used both during ANN index
build and at query time. This is a library consumed by the Index Manager
and, for brute-force/exact paths, directly by the Query Processor's
per-shard execution.

## Responsibilities
- Implement selectable similarity/distance functions:
  - Cosine similarity
  - Euclidean distance (L2)
  - Dot product (inner product)
  - Manhattan distance (L1)
  - Extensible interface for adding custom metrics later.
- Provide supporting numerical kernels: vector normalization, batch
  distance computation, quantization/dequantization arithmetic (for
  compressed vector representations used by the Index Manager, e.g.
  product quantization).
- Optimize for the target hardware: SIMD vectorization (AVX2/AVX-512/NEON),
  multi-threaded batch scoring, optional GPU acceleration as a future
  extension.
- Provide a brute-force exact k-NN implementation used as a correctness
  baseline and for small collections/shards where an ANN index isn't
  worthwhile.

## Out of Scope
- Index structure/graph maintenance (Index Manager).
- Any I/O or network calls — pure computation over in-memory vectors.

## Dependencies
- None (foundational library). Consumed by Index Manager and Query
  Processor.

## Open Questions
- Numeric precision: f32 only, or also f16/int8 quantized paths?
- SIMD strategy: hand-written intrinsics vs. relying on a compiler
  auto-vectorization + a portable fallback?
- How custom/user-defined metrics are registered and validated for safety.
- Threading model: per-request thread pool vs. shared worker pool across
  shards on a node.

## TODO
- [ ] Define the `SimilarityMetric` interface.
- [ ] Define benchmarking methodology (throughput, latency per metric).
- [ ] Decide quantization schemes supported (scalar, product quantization).
- [ ] SIMD kernel implementation plan per target architecture.
