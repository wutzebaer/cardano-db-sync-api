package de.peterspace.cardanodbsyncapi.service;

import jakarta.annotation.PostConstruct;
import java.sql.Statement;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * A function and materialized views this application adds to the database of db-sync, and their
 * hourly refresh.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class SchemaSetup {

  private final JdbcTemplate jdbcTemplate;
  private final MaterializedViews materializedViews;

  @PostConstruct
  public void init() {
    // Indexes on the tables of db-sync can only be created by their owner, the superuser. This
    // application logs in without those rights: its indexes there are created by the service
    // dbsync-api-role of the server (stacks/pool/cron/dbsync-api-role.sh in the repository pool).
    // What follows belongs to this application and is owned by its database user

    log.info("Creating function ct_cip68_metadata");
    jdbcTemplate.execute(
        """
        CREATE OR REPLACE FUNCTION ct_cip68_metadata(p_policy bytea, p_name bytea)
        RETURNS jsonb
        LANGUAGE plpgsql STABLE AS $$
        BEGIN
          IF p_name IS NULL OR length(p_name) < 4
             OR substring(p_name from 1 for 4) NOT IN (
               {owned}
             ) THEN
            RETURN NULL;
          END IF;
          RETURN (
            SELECT d.value->'fields'->0
            FROM multi_asset ref
            JOIN ma_tx_out mto ON mto.ident = ref.id
            JOIN tx_out txo ON txo.id = mto.tx_out_id AND txo.consumed_by_tx_id IS NULL
            JOIN datum d ON d.hash = txo.data_hash
            WHERE ref.policy = p_policy
              AND ref.name = decode('000643b0', 'hex') || substring(p_name from 5)
            LIMIT 1
          );
        END;
        $$;
        """
            .replace("{owned}", Cip68.OWNED_LABELS_SQL));

    log.info("Creating materialized view ct_ma_owners");
    if (materializedViewNeedsRebuild("ct_ma_owners", "address_id")) {
      jdbcTemplate.execute("DROP MATERIALIZED VIEW IF EXISTS ct_ma_owners CASCADE;");
      jdbcTemplate.execute(
          """
          CREATE MATERIALIZED VIEW ct_ma_owners AS
          select
          	coalesce(sa."view" , a.address) address
          	,sum(mto.quantity) quantity
          	,ma."policy" "policy"
          	,array_agg(distinct encode(ma."name", 'hex'))  maNames
          from multi_asset ma
          join ma_tx_out mto on ma.id=mto.ident
          join tx_out txo on txo.id=mto.tx_out_id
          join address a on a.id=txo.address_id
          left join stake_address sa on sa.id=txo.stake_address_id
          where
          txo.consumed_by_tx_id is null
          group by ma."policy", coalesce(sa."view" , a.address)
          WITH NO DATA;
          """);
    }

    log.info("Creating index ct_ma_owners_address_policy");
    jdbcTemplate.execute(
        "CREATE UNIQUE INDEX IF NOT EXISTS ct_ma_owners_address_policy ON ct_ma_owners (address, policy);");

    log.info("Creating index ct_idx_ma_owners_policy");
    jdbcTemplate.execute(
        "CREATE INDEX IF NOT EXISTS ct_idx_ma_owners_policy ON ct_ma_owners (policy);");

    log.info("Creating materialized view ct_minswap_pools");
    // id_a and id_b identify a row, which a refresh without locking out readers needs
    if (materializedViewNeedsRebuild("ct_minswap_pools", "id_a", "address_id")) {
      jdbcTemplate.execute("DROP MATERIALIZED VIEW IF EXISTS ct_minswap_pools CASCADE;");
      jdbcTemplate.execute(
          """
          	CREATE MATERIALIZED VIEW ct_minswap_pools AS
          		select
          			ma_a."policy" policy_a,
          			ma_a."name" name_a,
          			mto_a.quantity quantity_a,
          			ma_b."policy" policy_b,
          			ma_b."name" name_b,
          			coalesce(mto_b.quantity, txo.value) quantity_b,
          			mto_a.id id_a,
          			coalesce(mto_b.id, 0) id_b
          		from tx_out txo
          		join ma_tx_out mto_a on mto_a.tx_out_id=txo.id
          		join multi_asset ma_a on ma_a.id=mto_a.ident and ma_a."policy" != decode('f5808c2c990d86da54bfc97d89cee6efa20cd8461616359478d96b4c', 'hex')
          		left join (ma_tx_out mto_b join multi_asset ma_b on ma_b.id = mto_b.ident and ma_b."policy" != decode('f5808c2c990d86da54bfc97d89cee6efa20cd8461616359478d96b4c', 'hex')) on mto_b.tx_out_id = txo.id and mto_b.id != mto_a.id
          		where
          			txo.consumed_by_tx_id is null
          			and txo.address_id in (select a.id from address a where a.payment_cred = decode('ea07b733d932129c378af627436e7cbc2ef0bf96e0036bb51b3bde6b', 'hex'))
          	WITH NO DATA;
          """);
    }

    log.info("Creating index ct_minswap_pools_idx");
    jdbcTemplate.execute(
        "CREATE INDEX IF NOT EXISTS ct_minswap_pools_idx ON ct_minswap_pools (policy_a, name_a);");

    log.info("Creating index ct_minswap_pools_key");
    jdbcTemplate.execute(
        "CREATE UNIQUE INDEX IF NOT EXISTS ct_minswap_pools_key ON ct_minswap_pools (id_a, id_b);");

    log.info("Creating materialized view ct_stranded");
    // stake addresses that delegated to a pool whose retirement has since taken effect, or that is
    // announced, with the ADA on them now. A retirement clears every delegation to the pool: they
    // earn nothing until they delegate again, also when the pool registers again later. A
    // retirement counts when neither a registration nor a new announcement of the pool came before
    // its epoch; an address deregistered after its delegation is left out. last_transaction: when
    // the address last spent one of its outputs (its owner signed), from the highest spending tx
    // id.
    // Balance and activity come from one pass over tx_out, which takes long: the view is refreshed
    // once per epoch, refreshed_epoch says for which. The + 0 keeps the planner off the index on
    // stake_address_id: walking all of tx_out through it reads the table in random order, one
    // sequential read with a hash of the addresses is much faster
    if (materializedViewNeedsRebuild(
        "ct_stranded", "pool_hash_id", "announced_epoch", "refreshed_epoch")) {
      jdbcTemplate.execute("DROP MATERIALIZED VIEW IF EXISTS ct_stranded CASCADE;");
      jdbcTemplate.execute(
          """
          CREATE MATERIALIZED VIEW ct_stranded AS
          with announced as (
          	select pr.hash_id, pr.retiring_epoch, pr.announced_tx_id, b.epoch_no announced_epoch
          	from pool_retire pr join tx t on t.id = pr.announced_tx_id join block b on b.id = t.block_id
          ),
          effective as (
          	select a.hash_id, a.retiring_epoch from announced a
          	where not exists (
          		select 1 from pool_update pu join tx t on t.id = pu.registered_tx_id join block b on b.id = t.block_id
          		where pu.hash_id = a.hash_id and pu.registered_tx_id > a.announced_tx_id and b.epoch_no < a.retiring_epoch)
          	and not exists (
          		select 1 from announced a2
          		where a2.hash_id = a.hash_id and a2.announced_tx_id > a.announced_tx_id and a2.announced_epoch < a.retiring_epoch)
          ),
          last_delegation as materialized (
          	select distinct on (d.addr_id) d.addr_id, d.pool_hash_id, d.tx_id from delegation d order by d.addr_id, d.id desc
          ),
          stranded as materialized (
          	select d.addr_id, d.pool_hash_id, r.retiring_epoch
          	from last_delegation d
          	join tx t on t.id = d.tx_id join block b on b.id = t.block_id
          	join lateral (
          		select min(e.retiring_epoch) retiring_epoch from effective e
          		where e.hash_id = d.pool_hash_id and e.retiring_epoch > b.epoch_no
          	) r on r.retiring_epoch is not null
          	where d.pool_hash_id in (select hash_id from effective)
          	and not exists (select 1 from stake_deregistration sd where sd.addr_id = d.addr_id and sd.tx_id > d.tx_id)
          ),
          activity as materialized (
          	select txo.stake_address_id addr_id,
          		coalesce(sum(txo.value) filter (where txo.consumed_by_tx_id is null), 0)::bigint amount,
          		max(txo.consumed_by_tx_id) spent_tx_id
          	from tx_out txo
          	where txo.stake_address_id + 0 in (select addr_id from stranded)
          	group by txo.stake_address_id
          )
          select s.addr_id, s.pool_hash_id, s.retiring_epoch, coalesce(a.amount, 0) amount,
          	extract(epoch from b.time)::bigint last_transaction,
          	(select max(epoch_no) from block) refreshed_epoch
          from stranded s
          left join activity a on a.addr_id = s.addr_id
          left join tx t on t.id = a.spent_tx_id
          left join block b on b.id = t.block_id
          WITH NO DATA;
          """);
    }

    log.info("Creating index ct_stranded_addr");
    jdbcTemplate.execute(
        "CREATE UNIQUE INDEX IF NOT EXISTS ct_stranded_addr ON ct_stranded (addr_id);");

    log.info("Creating index ct_stranded_pool");
    jdbcTemplate.execute(
        "CREATE INDEX IF NOT EXISTS ct_stranded_pool ON ct_stranded (pool_hash_id);");

    log.info("Indexes created");
  }

  /** A view is rebuilt when it is missing or its definition lacks one of the given parts. */
  private boolean materializedViewNeedsRebuild(String viewName, String... requiredParts) {
    try {
      String def =
          jdbcTemplate.queryForObject(
              "select pg_get_viewdef(to_regclass('public.' || ?), true)", String.class, viewName);
      if (def == null || !def.contains("consumed_by_tx_id")) {
        return true;
      }
      for (String part : requiredParts) {
        if (!def.contains(part)) {
          return true;
        }
      }
      return false;
    } catch (DataAccessException e) {
      return true;
    }
  }

  // every hour, at the half hour so that it does not start together with the Minswap view
  @Scheduled(cron = "0 30 * * * *")
  public void updateOwnerView() {
    // With the 64 MB of the server the unspent outputs do not fit into the memory of the hash join.
    // Postgres then writes all of ma_tx_out, over a billion rows, into temporary files to join it
    // in parts: 50 GB every hour. With 256 MB they fit, and 2.6 GB are written for the sort alone
    refreshMaterializedView("ct_ma_owners", "256MB");
  }

  @Scheduled(cron = "0 0 * * * *")
  public void updateMinswapView() {
    refreshMaterializedView("ct_minswap_pools");
  }

  // checked every hour, a quarter to the hour, apart from the other views; refreshed when it is
  // empty or a new epoch has begun since its last refresh
  @Scheduled(cron = "0 45 * * * *")
  public void updateStrandedView() {
    if (materializedViews.isPopulated("ct_stranded")) {
      Boolean current =
          jdbcTemplate.queryForObject(
              "select coalesce((select refreshed_epoch from ct_stranded limit 1), -1)"
                  + " >= (select max(epoch_no) from block)",
              Boolean.class);
      if (Boolean.TRUE.equals(current)) {
        return;
      }
    }
    refreshMaterializedView("ct_stranded");
  }

  private void refreshMaterializedView(String viewName) {
    refreshMaterializedView(viewName, null);
  }

  /**
   * @param workMem the work_mem the refresh runs with, null for that of the server. It holds for
   *     each sort and hash of each of the parallel workers, so the refresh can take many times it.
   */
  private void refreshMaterializedView(String viewName, String workMem) {
    log.info("Refreshing {}", viewName);
    long start = System.currentTimeMillis();
    // readers are only kept out while a view gets its first data, there is nothing to read then
    String refresh =
        materializedViews.isPopulated(viewName)
            ? "REFRESH MATERIALIZED VIEW CONCURRENTLY " + viewName
            : "REFRESH MATERIALIZED VIEW " + viewName;
    if (workMem == null) {
      jdbcTemplate.execute(refresh);
    } else {
      // on one connection, and taken back on it: the connection returns to the pool afterwards
      jdbcTemplate.execute(
          (ConnectionCallback<Void>)
              connection -> {
                try (Statement statement = connection.createStatement()) {
                  statement.execute("SET work_mem = '" + workMem + "'");
                  try {
                    statement.execute(refresh);
                  } finally {
                    statement.execute("RESET work_mem");
                  }
                }
                return null;
              });
    }
    log.info("Refreshed {} in {} ms", viewName, System.currentTimeMillis() - start);
  }
}
