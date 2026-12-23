package io.artemis.observability;

/**
 * One span of a trace, from its start to {@link #end}. For a request that is not sampled it is an object
 * that does nothing and is shared. The names of its attributes are the fixed ones of DES-011. Their text
 * is the caller's: give only ids and codes, never a key, a vector or part of a statement. A thread other
 * than the one that started it may use it.
 */
public interface Span {

    /** Sets an attribute; null changes nothing. */
    Span set(SpanAttribute attribute, String value);

    /** Sets an attribute. */
    Span set(SpanAttribute attribute, long value);

    /** The context inside this span: what runs in it, here or on another node, comes below the span. */
    RequestContext context();

    /** Ends the span; a second call changes nothing. */
    void end();
}
