package net.exylia.lib.block.fill;

/**
 * What a fill did.
 *
 * @param written blocks written
 * @param chunks  chunks it touched
 * @param nanos   time from start to the last block, wall clock
 * @since 1.748.0
 */
public record FillResult(int written, int chunks, long nanos) {
}
