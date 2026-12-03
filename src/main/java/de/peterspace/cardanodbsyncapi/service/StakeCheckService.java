package de.peterspace.cardanodbsyncapi.service;

import de.peterspace.cardanodbsyncapi.dto.StakeCheck;
import de.peterspace.cardanodbsyncapi.dto.StakeInfo;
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
          	,(select dh."view" from delegation_vote dv join drep_hash dh on dh.id = dv.drep_hash_id
          		where dv.addr_id = sa.id order by dv.id desc limit 1) drep_id
          	,(select ph."view" from pool_hash ph where ph.id = del.pool_hash_id) pool_hash
          	-- a refund returns the deposit of a retired pool, it is not earned
          	,(select coalesce(sum(r.amount), 0) from reward r
          		where r.addr_id = sa.id and r.pool_id = del.pool_hash_id and r.type <> 'refund') pool_rewards
          from stake_address sa
          left join lateral (
          	select d.pool_hash_id
          	from delegation d
          	where d.addr_id = sa.id
          		-- a deregistration ends the delegation, only what was delegated after it counts
          		and d.tx_id > coalesce((select max(sd.tx_id) from stake_deregistration sd where sd.addr_id = sa.id), 0)
          	order by d.id desc limit 1
          ) del on true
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
                registered && poolHash != null ? poolService.getPoolCheck(poolHash) : null,
                registered ? rs.getLong("pool_rewards") : 0);
          },
          epoch,
          epoch,
          stakeAddress);
    } catch (EmptyResultDataAccessException e) {
      return null;
    }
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

  /** Replaced by getStakeCheck, kept until the last caller has moved. */
  @Deprecated
  public StakeInfo getStakeInfo(String stakeAddress) {
    try {
      return jdbcTemplate.queryForObject(
          """
          select
          	(select sum(value) from tx_out utxo where utxo.stake_address_id=d.addr_id and utxo.consumed_by_tx_id is null) stake
          	,(select view from pool_hash ph where ph.id=d.pool_hash_id order by id desc limit 1) pool_hash
          	,(select ticker_name from off_chain_pool_data pod where pod.pool_id=d.pool_hash_id order by pod.pmr_id desc limit 1) ticker_name
          	,(select sum(amount) from epoch_stake es where es.pool_id=d.pool_hash_id and es.epoch_no = (select max(epoch_no) from epoch_stake es2 where es2.pool_id=d.pool_hash_id)) total_stake
          	-- a refund returns the deposit of a retired pool, it is not earned
          	,(select coalesce(sum(r.amount), 0) from reward r where r.addr_id=d.addr_id and r.pool_id=d.pool_hash_id and r.type <> 'refund') pool_rewards
          from delegation d
          join stake_address sa on sa.id=d.addr_id
          where sa."view"=?
          	-- a deregistration ends the delegation, only what was delegated after it counts
          	and d.tx_id > coalesce((select max(sd.tx_id) from stake_deregistration sd where sd.addr_id=d.addr_id), 0)
          order by d.id desc
          limit 1
          """,
          (rs, rowNum) ->
              new StakeInfo(
                  rs.getLong("stake"),
                  rs.getString("pool_hash"),
                  rs.getString("ticker_name"),
                  rs.getLong("total_stake"),
                  rs.getLong("pool_rewards")),
          stakeAddress);
    } catch (EmptyResultDataAccessException e) {
      return null;
    }
  }
}
