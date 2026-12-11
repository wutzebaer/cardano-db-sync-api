package de.peterspace.cardanodbsyncapi.service;

import de.peterspace.cardanodbsyncapi.dto.EpochReward;
import de.peterspace.cardanodbsyncapi.dto.StakeCheck;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** The staking state of a stake address: registration, pool, DRep and rewards. */
@Service
@RequiredArgsConstructor
public class StakeCheckService {

  private final JdbcTemplate jdbcTemplate;
  private final ChainService chainService;
  private final PoolService poolService;

  public StakeCheck getStakeCheck(String stakeAddress) {
    int epoch = chainService.currentEpoch();
    try {
      return jdbcTemplate.queryForObject(
          """
          select
          	-- a key registered again after a deregistration is registered
          	coalesce((select max(tx_id) from stake_registration where addr_id = sa.id), 0)
          		> coalesce((select max(tx_id) from stake_deregistration where addr_id = sa.id), 0) registered
          	,coalesce((select sum(utxo.value) from tx_out utxo where utxo.stake_address_id = sa.id and utxo.consumed_by_tx_id is null), 0) balance
          	,coalesce((select sum(amount) from reward where addr_id = sa.id and spendable_epoch <= ?), 0)
          		+ coalesce((select sum(amount) from reward_rest where addr_id = sa.id and spendable_epoch <= ?), 0)
          		- coalesce((select sum(amount) from withdrawal where addr_id = sa.id), 0) rewards_available
          	,vote.drep_id
          	,case
          		-- the two automatic choices are no DReps
          		when vote.drep_id is null or vote.drep_id in ('drep_always_abstain', 'drep_always_no_confidence') then null
          		-- its newest certificate with a deposit says whether a DRep is registered: paid in, or paid back
          		when not coalesce((select dr.deposit > 0 from drep_registration dr
          			where dr.drep_hash_id = vote.drep_hash_id and dr.deposit is not null order by dr.id desc limit 1), false) then 'retired'
          		when (select dd.active_until < dd.epoch_no from drep_distr dd
          			where dd.hash_id = vote.drep_hash_id and dd.epoch_no = (select max(epoch_no) from drep_distr)) then 'inactive'
          		else 'active' end drep_status
          	,(select ph."view" from pool_hash ph where ph.id = del.pool_hash_id) pool_hash
          	,del.active_epoch_no
          	,(select ph."view" from pool_hash ph where ph.id = prev.pool_hash_id) previous_pool_hash
          	,(select ocpd.ticker_name from off_chain_pool_data ocpd
          		where ocpd.pool_id = prev.pool_hash_id order by ocpd.id desc limit 1) previous_pool_ticker
          	-- a refund returns the deposit of a retired pool, it is not earned
          	,(select coalesce(sum(r.amount), 0) from reward r
          		where r.addr_id = sa.id and r.pool_id = del.pool_hash_id and r.type <> 'refund') pool_rewards
          from stake_address sa
          left join lateral (
          	select d.id, d.pool_hash_id, d.active_epoch_no
          	from delegation d
          	where d.addr_id = sa.id
          		-- a deregistration ends the delegation, only what was delegated after it counts
          		and d.tx_id > coalesce((select max(sd.tx_id) from stake_deregistration sd where sd.addr_id = sa.id), 0)
          	order by d.id desc limit 1
          ) del on true
          -- the delegation before it: its pool is the one the rewards follow until the newest counts
          left join lateral (
          	select d.pool_hash_id
          	from delegation d
          	where d.addr_id = sa.id and d.id < del.id
          		and d.tx_id > coalesce((select max(sd.tx_id) from stake_deregistration sd where sd.addr_id = sa.id), 0)
          	order by d.id desc limit 1
          ) prev on true
          left join lateral (
          	select dh."view" drep_id, dv.drep_hash_id
          	from delegation_vote dv join drep_hash dh on dh.id = dv.drep_hash_id
          	where dv.addr_id = sa.id order by dv.id desc limit 1
          ) vote on true
          where sa."view" = ?
          """,
          (rs, rowNum) -> {
            boolean registered = rs.getBoolean("registered");
            String poolHash = rs.getString("pool_hash");
            return new StakeCheck(
                stakeAddress,
                epoch,
                registered,
                rs.getLong("balance"),
                // a deregistration pays the rewards out, what the sums leave is rounding of history
                registered ? Math.max(0, rs.getLong("rewards_available")) : 0,
                // delegations end with the registration
                registered ? rs.getString("drep_id") : null,
                registered ? rs.getString("drep_status") : null,
                registered && poolHash != null ? poolService.getPoolCheck(poolHash) : null,
                registered ? rs.getLong("pool_rewards") : 0,
                registered && poolHash != null ? rs.getInt("active_epoch_no") : null,
                registered ? rs.getString("previous_pool_hash") : null,
                registered ? rs.getString("previous_pool_ticker") : null);
          },
          epoch,
          epoch,
          stakeAddress);
    } catch (EmptyResultDataAccessException e) {
      return null;
    }
  }

  /** How many epochs the list of recent rewards covers, the running one included. */
  private static final int RECENT_EPOCHS = 12;

  /**
   * The staking rewards of a stake address for each of the last epochs, by the epoch they were paid
   * in, oldest first. An epoch without a payout is in the list with 0, an unknown address gets
   * zeros throughout. Refunds of a retired pool's deposit are not rewards.
   */
  public List<EpochReward> getRecentRewards(String stakeAddress) {
    int epoch = chainService.currentEpoch();
    return jdbcTemplate.query(
        """
        select e.epoch, coalesce(sum(r.amount), 0) amount
        from generate_series(?, ?) e(epoch)
        left join reward r on r.spendable_epoch = e.epoch and r.type <> 'refund'
        	and r.addr_id = (select sa.id from stake_address sa where sa."view" = ?)
        group by e.epoch
        order by e.epoch
        """,
        (rs, rowNum) -> new EpochReward(rs.getInt("epoch"), rs.getLong("amount")),
        epoch - RECENT_EPOCHS + 1,
        epoch,
        stakeAddress);
  }

  /**
   * Bech32 ids of the pools a stake address is an owner of: its ADA count as their pledge. By the
   * latest registration of each pool, without pools that have retired since.
   */
  public List<String> getOwnedPools(String stakeAddress) {
    return jdbcTemplate.queryForList(
        """
        select ph."view"
        from stake_address sa
        join pool_owner po on po.addr_id = sa.id
        join pool_update pu on pu.id = po.pool_update_id
        join pool_hash ph on ph.id = pu.hash_id
        where sa."view" = ?
        	and pu.id = (select max(pu2.id) from pool_update pu2 where pu2.hash_id = pu.hash_id)
        	and not exists (
        		select 1 from pool_retire pr
        		where pr.hash_id = pu.hash_id and pr.announced_tx_id > pu.registered_tx_id
        			and pr.retiring_epoch <= ?)
        order by ph."view"
        """,
        String.class,
        stakeAddress,
        chainService.currentEpoch());
  }
}
