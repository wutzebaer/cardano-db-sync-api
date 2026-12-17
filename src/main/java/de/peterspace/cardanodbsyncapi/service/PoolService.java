package de.peterspace.cardanodbsyncapi.service;

import de.peterspace.cardanodbsyncapi.dto.EpochBlocks;
import de.peterspace.cardanodbsyncapi.dto.EpochStake;
import de.peterspace.cardanodbsyncapi.dto.PoolBlock;
import de.peterspace.cardanodbsyncapi.dto.PoolCheck;
import de.peterspace.cardanodbsyncapi.dto.PoolDelegator;
import de.peterspace.cardanodbsyncapi.dto.PoolEpoch;
import de.peterspace.cardanodbsyncapi.dto.PoolEpochFacts;
import de.peterspace.cardanodbsyncapi.dto.PoolInfo;
import de.peterspace.cardanodbsyncapi.dto.PoolPerformance;
import de.peterspace.cardanodbsyncapi.dto.RetiredPool;
import de.peterspace.cardanodbsyncapi.dto.StrandedDelegator;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Stake pools: what a delegator should know about them, their blocks, epochs and owners. */
@Service
@RequiredArgsConstructor
public class PoolService {

  private final JdbcTemplate jdbcTemplate;
  private final ChainService chainService;
  private final MaterializedViews materializedViews;

  /** Epochs the returns of a pool are averaged over. */
  private static final int ROA_EPOCHS = 10;

  /** Rewards earned in an epoch are known two epoch boundaries later. */
  private static final int REWARD_DELAY_EPOCHS = 2;

  private static final long MAX_LOVELACE = 45_000_000_000_000_000L;

  private static final int EPOCHS_PER_YEAR = 73;

  /**
   * One row per pool. Parameters of a registration count from its active epoch on, a retirement
   * only if it was announced after the last registration. The first two parameters are the current
   * epoch.
   */
  private static final String POOL_QUERY =
      """
      select
      	ph."view" pool_hash
      	,pod.ticker_name
      	,pod.json->>'name' pool_name
      	,pod.json->>'homepage' homepage
      	,coalesce(cur_pu.margin, next_pu.margin) margin
      	,coalesce(cur_pu.fixed_cost, next_pu.fixed_cost) fixed_cost
      	,coalesce(cur_pu.pledge, next_pu.pledge) pledge
      	,next_pu.margin next_margin
      	,next_pu.fixed_cost next_fixed_cost
      	,pr.retiring_epoch
      	,coalesce(st.stake, 0) active_stake
      	,coalesce(st.delegators, 0) delegators
      	,odrep."view" operator_drep_id
      	,(select d.given_name
      		from drep_registration dr
      		join off_chain_vote_data o on o.voting_anchor_id = dr.voting_anchor_id
      		join off_chain_vote_drep_data d on d.off_chain_vote_data_id = o.id
      		where dr.drep_hash_id = odrep.id and d.given_name is not null
      		order by dr.id desc limit 1) operator_drep_name
      from pool_hash ph
      join lateral (
      	select pu.margin, pu.fixed_cost, pu.pledge, pu.registered_tx_id, pu.reward_addr_id
      	from pool_update pu where pu.hash_id = ph.id order by pu.id desc limit 1
      ) next_pu on true
      left join lateral (
      	-- where the account that receives the pool's rewards has delegated its own vote
      	select dh.id, dh."view"
      	from delegation_vote dv join drep_hash dh on dh.id = dv.drep_hash_id
      	where dv.addr_id = next_pu.reward_addr_id order by dv.id desc limit 1
      ) odrep on true
      left join lateral (
      	select pu.margin, pu.fixed_cost, pu.pledge
      	from pool_update pu where pu.hash_id = ph.id and pu.active_epoch_no <= ? order by pu.id desc limit 1
      ) cur_pu on true
      left join lateral (
      	select pr.retiring_epoch
      	from pool_retire pr where pr.hash_id = ph.id and pr.announced_tx_id > next_pu.registered_tx_id order by pr.id desc limit 1
      ) pr on true
      left join lateral (
      	-- off_chain_pool_data keeps every metadata a pool ever registered, the latest has the highest pmr_id
      	select pod.ticker_name, pod.json
      	from off_chain_pool_data pod where pod.pool_id = ph.id order by pod.pmr_id desc limit 1
      ) pod on true
      left join lateral (
      	select sum(es.amount) stake, count(*) delegators
      	from epoch_stake es where es.pool_id = ph.id and es.epoch_no = ?
      ) st on true
      where %s
      """;

  /** A pool is saturated at the k-th part of all ADA outside the reserves. */
  private long saturationStake() {
    return jdbcTemplate.queryForObject(
        """
        select ((? - (select reserves from ada_pots order by id desc limit 1))
        	/ (select optimal_pool_count from epoch_param order by id desc limit 1))::bigint
        """,
        Long.class,
        MAX_LOVELACE);
  }

  private PoolCheck toPoolCheck(ResultSet rs, long saturationStake) throws SQLException {
    double margin = rs.getDouble("margin");
    long fixedCost = rs.getLong("fixed_cost");
    double nextMargin = rs.getDouble("next_margin");
    long nextFixedCost = rs.getLong("next_fixed_cost");
    return new PoolCheck(
        rs.getString("pool_hash"),
        rs.getString("ticker_name"),
        rs.getString("pool_name"),
        rs.getString("homepage"),
        margin,
        fixedCost,
        rs.getLong("pledge"),
        nextMargin == margin ? null : nextMargin,
        nextFixedCost == fixedCost ? null : nextFixedCost,
        rs.getObject("retiring_epoch", Integer.class),
        rs.getLong("active_stake"),
        rs.getInt("delegators"),
        saturationStake,
        rs.getString("operator_drep_id"),
        rs.getString("operator_drep_name"));
  }

  public PoolCheck getPoolCheck(String poolHash) {
    int epoch = chainService.currentEpoch();
    long saturationStake = saturationStake();
    try {
      return jdbcTemplate.queryForObject(
          String.format(POOL_QUERY, "ph.\"view\" = ?"),
          (rs, rowNum) -> toPoolCheck(rs, saturationStake),
          epoch,
          epoch,
          poolHash);
    } catch (EmptyResultDataAccessException e) {
      return null;
    }
  }

  /**
   * Pools a delegator can move to without second thoughts: making blocks, not retiring, at most 1 %
   * margin and the minimum fixed cost, between 300 thousand and 30 million ADA of stake, which is
   * far from saturation and enough for regular blocks. Ordered by pool id, the caller picks.
   */
  public List<PoolCheck> getPoolAlternatives() {
    int epoch = chainService.currentEpoch();
    long saturationStake = saturationStake();
    return jdbcTemplate.query(
        String.format(
                POOL_QUERY,
                """
                ph.id in (
                	select es.pool_id from epoch_stake es where es.epoch_no = ?
                	group by es.pool_id having sum(es.amount) between 300000000000 and 30000000000000
                )
                and ph.id in (
                	select sl.pool_hash_id from block b join slot_leader sl on sl.id = b.slot_leader_id
                	where b.epoch_no >= ? - 5 and sl.pool_hash_id is not null
                	group by sl.pool_hash_id having count(*) >= 3
                )
                and next_pu.margin <= 0.01
                and cur_pu.margin <= 0.01
                and next_pu.fixed_cost <= (select min_pool_cost from epoch_param order by id desc limit 1)
                and pr.retiring_epoch is null
                and pod.ticker_name is not null
                """)
            + " order by ph.\"view\"",
        (rs, rowNum) -> toPoolCheck(rs, saturationStake),
        epoch,
        epoch,
        epoch,
        epoch);
  }

  public PoolPerformance getPoolPerformance(String poolHash) {
    Long poolId = idOf(poolHash);
    if (poolId == null) {
      return null;
    }
    int epoch = chainService.currentEpoch();
    int toEpoch = epoch - REWARD_DELAY_EPOCHS;
    int fromEpoch = toEpoch - ROA_EPOCHS + 1;

    // every member reward next to the stake it was earned with, so the pledge of the operator does
    // not thin it out
    Double roa =
        jdbcTemplate.queryForObject(
            """
            select (sum(r.amount)::numeric / nullif(sum(es.amount), 0) * ? * 100)::float8
            from reward r
            join epoch_stake es on es.addr_id = r.addr_id and es.epoch_no = r.earned_epoch and es.pool_id = r.pool_id
            where r.pool_id = ? and r.type = 'member' and r.earned_epoch between ? and ?
            """,
            Double.class,
            EPOCHS_PER_YEAR,
            poolId,
            fromEpoch,
            toEpoch);

    double networkRoa =
        jdbcTemplate.queryForObject(
            """
            select (
            	(select sum(amount) from reward where earned_epoch between ? and ? and type in ('member', 'leader'))::numeric
            	/ (select sum(amount) from epoch_stake where epoch_no between ? and ?) * ? * 100
            )::float8
            """,
            Double.class,
            fromEpoch,
            toEpoch,
            fromEpoch,
            toEpoch,
            EPOCHS_PER_YEAR);

    Map<Integer, Integer> blocksByEpoch = new TreeMap<>();
    for (int e = fromEpoch; e <= epoch; e++) {
      blocksByEpoch.put(e, 0);
    }
    jdbcTemplate.query(
        """
        select b.epoch_no, count(*) blocks
        from block b join slot_leader sl on sl.id = b.slot_leader_id
        where sl.pool_hash_id = ? and b.epoch_no >= ?
        group by b.epoch_no
        """,
        rs -> {
          blocksByEpoch.put(rs.getInt("epoch_no"), rs.getInt("blocks"));
        },
        poolId,
        fromEpoch);
    List<EpochBlocks> blocks = new ArrayList<>();
    blocksByEpoch.forEach((e, count) -> blocks.add(new EpochBlocks(e, count)));

    long lifetimeBlocks =
        jdbcTemplate.queryForObject(
            "select count(*) from block b join slot_leader sl on sl.id = b.slot_leader_id where sl.pool_hash_id = ?",
            Long.class,
            poolId);

    return new PoolPerformance(
        poolHash, fromEpoch, toEpoch, roa, networkRoa, blocks, lifetimeBlocks);
  }

  /**
   * One slot in twenty has a block (the active slot coefficient) and an epoch has 432,000 slots.
   */
  private static final double BLOCKS_PER_EPOCH = 21600;

  public PoolEpoch getPoolEpoch(String poolHash, int epoch) {
    try {
      return jdbcTemplate.queryForObject(
          """
          select
          	(select count(*) from block b join slot_leader sl on sl.id = b.slot_leader_id
          		where sl.pool_hash_id = ph.id and b.epoch_no = ?) blocks,
          	(select coalesce(sum(es.amount), 0) from epoch_stake es where es.epoch_no = ? and es.pool_id = ph.id) stake,
          	(select count(*) from epoch_stake es where es.epoch_no = ? and es.pool_id = ph.id) delegators,
          	-- db-sync writes a snapshot in parts: until it is complete the sums would be too small
          	(select coalesce(sum(es.amount), 0) from epoch_stake es where es.epoch_no = ?
          		and exists (select 1 from epoch_stake_progress p where p.epoch_no = es.epoch_no and p.completed)) total_stake
          from pool_hash ph
          where ph."view" = ?
          """,
          (rs, rowNum) -> {
            long stake = rs.getLong("stake");
            long totalStake = rs.getLong("total_stake");
            return new PoolEpoch(
                poolHash,
                epoch,
                rs.getInt("blocks"),
                stake,
                totalStake,
                rs.getInt("delegators"),
                totalStake > 0 ? BLOCKS_PER_EPOCH * stake / totalStake : null);
          },
          epoch,
          epoch,
          epoch,
          epoch,
          poolHash);
    } catch (EmptyResultDataAccessException e) {
      return null;
    }
  }

  /**
   * Stake addresses of the owners of a pool, whose ADA are its pledge, by its latest registration.
   * Empty for an unknown pool.
   */
  /**
   * Pools that have retired or announced it, with the addresses whose delegation the retirement
   * cleared and the ADA on them, the latest retirement first. Empty until the view has its first
   * data.
   */
  /** The most stranded addresses one answer lists */
  private static final int MAX_STRANDED = 20000;

  public List<RetiredPool> getRetiredPools() {
    if (!materializedViews.isPopulated("ct_stranded")) {
      return List.of();
    }
    return jdbcTemplate.query(
        """
        select ph."view" pool_hash, pod.ticker_name, pod.json ->> 'name' pool_name, s.retiring_epoch,
        	count(*) delegators, sum(s.amount) amount
        from ct_stranded s
        join pool_hash ph on ph.id = s.pool_hash_id
        left join lateral (
        	select x.ticker_name, x.json from off_chain_pool_data x where x.pool_id = s.pool_hash_id order by x.id desc limit 1
        ) pod on true
        where s.amount > 0
        group by ph."view", pod.ticker_name, pod.json ->> 'name', s.retiring_epoch
        order by s.retiring_epoch desc, sum(s.amount) desc
        """,
        (rs, rowNum) ->
            new RetiredPool(
                rs.getString("pool_hash"),
                rs.getString("ticker_name"),
                rs.getString("pool_name"),
                rs.getInt("retiring_epoch"),
                rs.getLong("delegators"),
                rs.getLong("amount")));
  }

  /**
   * Stake addresses whose delegation to a pool its retirement cleared or will clear, with the ADA
   * on them now, the largest first. Empty for a pool that has never retired.
   */
  public List<EpochStake> getStrandedDelegators(String poolHash) {
    if (!materializedViews.isPopulated("ct_stranded")) {
      return List.of();
    }
    return jdbcTemplate.query(
        """
        select sa."view", s.amount
        from ct_stranded s
        join pool_hash ph on ph.id = s.pool_hash_id
        join stake_address sa on sa.id = s.addr_id
        where ph."view" = ? and s.amount > 0
        order by s.amount desc
        """,
        (rs, rowNum) -> new EpochStake(rs.getString("view"), rs.getLong("amount")),
        poolHash);
  }

  /**
   * Like {@link #getStrandedDelegators}, with when each address last spent one of its outputs. Both
   * come from the hourly view ct_stranded. Without a pool the addresses of all retired pools, which
   * are many: the largest ones up to {@link #MAX_STRANDED}, so a minimum amount keeps the list whole.
   */
  public List<StrandedDelegator> getStrandedDelegatorActivity(String poolHash, long minAmount) {
    if (!materializedViews.isPopulated("ct_stranded")) {
      return List.of();
    }
    return jdbcTemplate.query(
        """
        select sa."view", s.retiring_epoch, s.amount, s.last_transaction, ph."view" pool_hash
        from ct_stranded s
        join pool_hash ph on ph.id = s.pool_hash_id
        join stake_address sa on sa.id = s.addr_id
        where s.amount > 0 and s.amount >= ?
        	and (cast(? as text) is null or ph."view" = cast(? as text))
        order by s.amount desc
        limit ?
        """,
        (rs, rowNum) ->
            new StrandedDelegator(
                rs.getString("view"),
                rs.getInt("retiring_epoch"),
                rs.getLong("amount"),
                rs.getObject("last_transaction") == null ? null : rs.getLong("last_transaction"),
                rs.getString("pool_hash")),
        minAmount,
        poolHash,
        poolHash,
        MAX_STRANDED);
  }

  /** The most delegators of a pool one answer lists: each one's outputs are read */
  private static final int MAX_DELEGATORS = 3000;

  /**
   * The largest stake addresses that delegate to a pool, retired or not, with the ADA on them and
   * when each last spent one of its outputs. Taken from the latest stake snapshot of the pool, those
   * that have moved on since left out. The + 0 keeps the planner off the index on
   * consumed_by_tx_id, which it would walk backwards for every address.
   */
  public List<PoolDelegator> getPoolDelegators(String poolHash) {
    return jdbcTemplate.query(
        """
        with pool as (select id from pool_hash where "view" = ?),
        largest as materialized (
        	select es.addr_id
        	from epoch_stake es
        	join lateral (
        		select x.pool_hash_id, x.tx_id from delegation x where x.addr_id = es.addr_id order by x.id desc limit 1
        	) l on l.pool_hash_id = es.pool_id
        	where es.pool_id = (select id from pool) and es.amount > 0
        	and es.epoch_no = (select max(e.epoch_no) from epoch_stake e where e.pool_id = (select id from pool))
        	and not exists (select 1 from stake_deregistration sd where sd.addr_id = es.addr_id and sd.tx_id > l.tx_id)
        	order by es.amount desc limit ?
        )
        select sa."view", a.amount, extract(epoch from b.time)::bigint last_transaction
        from largest l
        join stake_address sa on sa.id = l.addr_id
        join lateral (
        	select sum(o.value) filter (where o.consumed_by_tx_id is null)::bigint amount, max(o.consumed_by_tx_id + 0) tx_id
        	from tx_out o where o.stake_address_id = l.addr_id
        ) a on a.amount > 0
        left join tx t on t.id = a.tx_id
        left join block b on b.id = t.block_id
        order by a.amount desc
        """,
        (rs, rowNum) ->
            new PoolDelegator(
                rs.getString("view"),
                rs.getLong("amount"),
                rs.getObject("last_transaction") == null ? null : rs.getLong("last_transaction")),
        poolHash,
        MAX_DELEGATORS);
  }

  public List<String> getPoolOwners(String poolHash) {
    return jdbcTemplate.queryForList(
        """
        select sa."view"
        from pool_hash ph
        join pool_update pu on pu.hash_id = ph.id
        join pool_owner po on po.pool_update_id = pu.id
        join stake_address sa on sa.id = po.addr_id
        where ph."view" = ?
        	and pu.id = (select max(pu2.id) from pool_update pu2 where pu2.hash_id = ph.id)
        order by sa."view"
        """,
        String.class,
        poolHash);
  }

  /** The block a pool made last, null for a pool that is unknown or has never made one. */
  public PoolBlock getPoolLatestBlock(String poolHash) {
    List<PoolBlock> blocks =
        jdbcTemplate.query(
            """
            select b.block_no, b.slot_no, b.epoch_no, extract(epoch from b.time)::bigint unix_time,
            	encode(b.hash, 'hex') hash, b.tx_count, b.size,
            	(select coalesce(sum(tx.fee), 0) from tx where tx.block_id = b.id) fees,
            	(select coalesce(sum(tx.out_sum), 0) from tx where tx.block_id = b.id) moved,
            	(select count(*) from block e where e.slot_leader_id = sl.id and e.epoch_no = b.epoch_no) epoch_blocks,
            	(select count(*) from block l join slot_leader sl2 on sl2.id = l.slot_leader_id
            		where sl2.pool_hash_id = ph.id) lifetime_blocks,
            	b.size::float / (select max_block_size from epoch_param where epoch_no = b.epoch_no) fill,
            	(select max(block_no) from block) - b.block_no confirmations
            from pool_hash ph
            join slot_leader sl on sl.pool_hash_id = ph.id
            join block b on b.slot_leader_id = sl.id
            where ph."view" = ?
            order by b.block_no desc
            limit 1
            """,
            (rs, rowNum) ->
                new PoolBlock(
                    poolHash,
                    rs.getLong("block_no"),
                    rs.getLong("slot_no"),
                    rs.getInt("epoch_no"),
                    rs.getLong("unix_time"),
                    rs.getString("hash"),
                    rs.getLong("tx_count"),
                    rs.getLong("size"),
                    rs.getObject("fill") == null ? null : rs.getDouble("fill"),
                    rs.getLong("fees"),
                    rs.getLong("moved"),
                    rs.getInt("epoch_blocks"),
                    rs.getLong("lifetime_blocks"),
                    rs.getLong("confirmations")),
            poolHash);
    return blocks.isEmpty() ? null : blocks.get(0);
  }

  /**
   * Numbers around one epoch of a pool: what its blocks carried, its history and its place among
   * the pools. Several small queries, together they are far faster than one. Null for an unknown
   * pool.
   */
  public PoolEpochFacts getPoolEpochFacts(String poolHash, int epoch) {
    Long knownId = idOf(poolHash);
    if (knownId == null) {
      return null;
    }
    long poolId = knownId;
    PoolEpochFacts.PoolEpochFactsBuilder facts =
        PoolEpochFacts.builder().poolHash(poolHash).epoch(epoch);

    List<Long> txIds = new ArrayList<>();
    jdbcTemplate.query(
        """
        select count(distinct b.id) blocks, count(tx.id) transactions,
        	coalesce(sum(tx.out_sum), 0) moved, coalesce(sum(tx.fee), 0) fees, max(tx.out_sum) largest,
        	max(b.block_no) last_block_no,
        	avg(b.size)::float / (select max_block_size from epoch_param where epoch_no = ?) fill,
        	array_remove(array_agg(tx.id), null) tx_ids
        from block b
        join slot_leader sl on sl.id = b.slot_leader_id
        left join tx on tx.block_id = b.id
        where sl.pool_hash_id = ? and b.epoch_no = ?
        """,
        rs -> {
          facts
              .blocks(rs.getInt("blocks"))
              .transactions(rs.getLong("transactions"))
              .lovelaceMoved(rs.getLong("moved"))
              .fees(rs.getLong("fees"))
              .largestTransaction(rs.getObject("largest") == null ? null : rs.getLong("largest"))
              .lastBlockNo(
                  rs.getObject("last_block_no") == null ? null : rs.getLong("last_block_no"))
              .blockFill(rs.getObject("fill") == null ? null : rs.getDouble("fill"));
          // without a block of the pool the aggregate has no rows and the array is null
          Array ids = rs.getArray("tx_ids");
          if (ids != null) {
            for (Long id : (Long[]) ids.getArray()) {
              txIds.add(id);
            }
          }
        },
        epoch,
        poolId,
        epoch);

    if (txIds.isEmpty()) {
      facts.tokenOutputs(0).scriptRuns(0).tokensMinted(0);
    } else {
      Long[] ids = txIds.toArray(Long[]::new);
      facts
          .tokenOutputs(
              jdbcTemplate.queryForObject(
                  "select count(*) from ma_tx_out mto join tx_out o on o.id = mto.tx_out_id where o.tx_id = any(?)",
                  Long.class,
                  (Object) ids))
          // fast through the index on redeemer (tx_id, purpose, index) that Koios brings
          .scriptRuns(
              jdbcTemplate.queryForObject(
                  "select count(*) from redeemer where tx_id = any(?)", Long.class, (Object) ids))
          .tokensMinted(
              jdbcTemplate.queryForObject(
                  "select count(*) from ma_tx_mint where tx_id = any(?) and quantity > 0",
                  Long.class,
                  (Object) ids));
    }

    jdbcTemplate.query(
        """
        select
        	(select count(*) from block where epoch_no = ?) network_blocks,
        	(select min(active_epoch_no) from pool_update where hash_id = ?) registered_epoch,
        	(select coalesce(sum(amount), 0) from epoch_stake where epoch_no = ? and pool_id = ?) previous_stake,
        	(select count(*) from epoch_stake where epoch_no = ? and pool_id = ?) previous_delegators,
        	(select coalesce(sum(amount), 0) from reward where pool_id = ? and type = 'member') delegator_rewards
        """,
        rs -> {
          facts
              .networkBlocks(rs.getLong("network_blocks"))
              .registeredEpoch(
                  rs.getObject("registered_epoch") == null ? null : rs.getInt("registered_epoch"))
              .previousStake(rs.getLong("previous_stake"))
              .previousDelegators(rs.getInt("previous_delegators"))
              .delegatorRewards(rs.getLong("delegator_rewards"));
        },
        epoch,
        poolId,
        epoch - 1,
        poolId,
        epoch - 1,
        poolId,
        poolId);

    // blocks per epoch of the pool's life, for the total, the epochs with a block and the streak
    TreeMap<Integer, Long> blocksPerEpoch = new TreeMap<>();
    jdbcTemplate.query(
        """
        select b.epoch_no, count(*) blocks from block b join slot_leader sl on sl.id = b.slot_leader_id
        where sl.pool_hash_id = ? and b.epoch_no <= ? group by b.epoch_no
        """,
        rs -> {
          blocksPerEpoch.put(rs.getInt("epoch_no"), rs.getLong("blocks"));
        },
        poolId,
        epoch);
    int streak = 0;
    while (blocksPerEpoch.containsKey(epoch - streak)) {
      streak++;
    }
    facts
        .lifetimeBlocks(blocksPerEpoch.values().stream().mapToLong(Long::longValue).sum())
        .epochsWithBlocks(blocksPerEpoch.size())
        .blockStreak(streak);

    jdbcTemplate.query(
        """
        with x as (select pool_id, sum(amount) s from epoch_stake where epoch_no = ? group by pool_id)
        select (select count(*) from x) pools,
        	(select count(*) + 1 from x where s > (select s from x where pool_id = ?)) place,
        	exists (select 1 from x where pool_id = ?) staked
        """,
        rs -> {
          facts.rankedPools(rs.getInt("pools"));
          facts.stakeRank(rs.getBoolean("staked") ? rs.getInt("place") : null);
        },
        epoch,
        poolId,
        poolId);
    return facts.build();
  }

  /** Every pool once, with the ticker of its most recent metadata. */
  public List<PoolInfo> getPoolList() {
    return jdbcTemplate.query(
        """
        select ticker_name, pool_hash
        from (
        	-- off_chain_pool_data keeps every metadata a pool ever registered, the latest has the highest pmr_id
        	select distinct on (pod.pool_id) pod.ticker_name, ph."view" pool_hash
        	from off_chain_pool_data pod
        	join pool_hash ph on ph.id=pod.pool_id
        	order by pod.pool_id, pod.pmr_id desc
        ) latest
        order by ticker_name
        """,
        (rs, rowNum) -> new PoolInfo(rs.getString("ticker_name"), rs.getString("pool_hash")));
  }

  public List<EpochStake> getEpochStake(String poolHash, int epoch) {
    return jdbcTemplate.query(
        """
        select
        	sa."view" stake_address,
        	es.amount
        from pool_hash ph
        join epoch_stake es on es.pool_id=ph.id
        join stake_address sa on sa.id=es.addr_id
        where
        ph.view=?
        and epoch_no=?
        """,
        (rs, rowNum) -> new EpochStake(rs.getString("stake_address"), rs.getLong("amount")),
        poolHash,
        epoch);
  }

  /** The id of a pool in the database, null for an unknown pool. */
  private Long idOf(String poolHash) {
    List<Long> ids =
        jdbcTemplate.queryForList(
            "select id from pool_hash where \"view\" = ?", Long.class, poolHash);
    return ids.isEmpty() ? null : ids.get(0);
  }
}
