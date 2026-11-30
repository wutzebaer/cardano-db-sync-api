package de.peterspace.cardanodbsyncapi.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Value;

/** The block a pool made last and what it carried. Amounts in lovelace. */
@Value
public class PoolBlock {
  @NotNull String poolHash;

  @NotNull long blockNo;

  @NotNull long slot;

  @NotNull int epoch;

  /** When the block was made, in seconds since 1970. */
  @NotNull long unixTime;

  @NotNull String hash;

  @NotNull long transactions;

  /** Bytes of the block. */
  @NotNull long size;

  /** Size against the most a block may have, 0 to 1. Null if the epoch has no parameters yet. */
  Double fill;

  @NotNull long fees;

  /** Sum of the outputs of its transactions. */
  @NotNull long lovelaceMoved;

  /** Blocks of the pool in the epoch of this block, this one included. */
  @NotNull int epochBlocks;

  /** Blocks the pool has made in all, this one included. */
  @NotNull long lifetimeBlocks;

  /** Blocks the chain has added on top since. A fresh block can still lose against another one. */
  @NotNull long confirmations;
}
