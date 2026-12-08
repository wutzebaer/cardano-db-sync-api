package de.peterspace.cardanodbsyncapi.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Value;

/** The staking state of a stake address: registration, pool, DRep and rewards. */
@Value
public class StakeCheck {
  @NotNull String stakeAddress;
  @NotNull int currentEpoch;

  /** False for a stake key that was never registered or has been deregistered. */
  @NotNull boolean registered;

  /** Lovelace in unspent outputs of the stake address. */
  @NotNull long balance;

  /** Lovelace of rewards that can be withdrawn now. */
  @NotNull long rewardsAvailable;

  /**
   * The DRep the stake address delegates its vote to: a drep1… id, drep_always_abstain or
   * drep_always_no_confidence. Null without a vote delegation, rewards cannot be withdrawn then.
   */
  String drepId;

  /**
   * How the DRep in drepId stands: "active", "inactive" if it has not voted for so long that the
   * ADA delegated to it no longer count in votes, or "retired" if it is not registered (any more).
   * Null without a DRep, which the two automatic choices are not.
   */
  String drepStatus;

  /** Null if the stake address is not delegated to a pool. */
  PoolCheck pool;

  /**
   * Lovelace of all rewards the stake address earned with its current pool, deposits that were
   * refunded not counted. 0 without a pool.
   */
  @NotNull long poolRewards;

  /**
   * First epoch whose stake snapshot holds the current pool delegation: two epoch boundaries after
   * the certificate. Null without a pool.
   */
  Integer delegationActiveEpoch;

  /**
   * Bech32 id of the pool delegated to before the current one, since the last registration of the
   * key. Until delegationActiveEpoch the rewards still follow it. Null if there was none.
   */
  String previousPoolHash;

  /** Ticker of the previous pool, null if it has none or there was none. */
  String previousPoolTicker;
}
