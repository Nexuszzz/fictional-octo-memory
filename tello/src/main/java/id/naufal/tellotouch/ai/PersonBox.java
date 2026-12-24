package id.naufal.tellotouch.ai;

/** Normalized coordinates in the original video image, before viewport fitting. */
public record PersonBox(float left, float top, float right, float bottom, float score) { }
