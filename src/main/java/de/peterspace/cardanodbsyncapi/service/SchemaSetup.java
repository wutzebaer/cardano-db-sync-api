package de.peterspace.cardanodbsyncapi.service;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Indexes, a function and materialized views this application adds to the database of db-sync, and
 * their hourly refresh.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class SchemaSetup {

  private final JdbcTemplate jdbcTemplate;
  private final MaterializedViews materializedViews;

  @PostConstruct
  public void init() {
    // Koios, which runs on the same database, brings indexes on ma_tx_mint (ident, tx_id),
    // ma_tx_out (ident) and redeemer (tx_id, purpose, index): they are not built a second time here

    log.info("Creating index ct_idx_multi_asset_fingerprint");
    jdbcTemplate.execute(
        "CREATE INDEX IF NOT EXISTS ct_idx_multi_asset_fingerprint ON multi_asset USING btree (fingerprint);");

    log.info("Creating index ct_tx_metadata_tx_id_key_index");
    jdbcTemplate.execute(
        "CREATE INDEX IF NOT EXISTS ct_tx_metadata_tx_id_key_index ON tx_metadata USING btree (tx_id, key);");

    // db-sync keeps addresses in their own table (tx_out use_address_table, as Koios needs it):
    // an output points to its address, the payment part is found there. db-sync indexes
    // address.payment_cred and tx_out.address_id itself, this one only holds the unspent outputs
    log.info("Creating index ct_idx_tx_out_unspent_address_id");
    jdbcTemplate.execute(
        "CREATE INDEX IF NOT EXISTS ct_idx_tx_out_unspent_address_id ON tx_out (address_id) WHERE consumed_by_tx_id IS NULL;");

    log.info("Creating index ct_idx_tx_out_unspent_stake_address_id");
    jdbcTemplate.execute(
        "CREATE INDEX IF NOT EXISTS ct_idx_tx_out_unspent_stake_address_id ON tx_out (stake_address_id) WHERE consumed_by_tx_id IS NULL;");

    log.info("Creating index ct_idx_epoch_stake_pool_id_epoch_no");
    jdbcTemplate.execute(
        "CREATE INDEX IF NOT EXISTS ct_idx_epoch_stake_pool_id_epoch_no ON epoch_stake (pool_id, epoch_no);");

    log.info("Creating index ct_idx_pool_hash_view");
    jdbcTemplate.execute("CREATE INDEX IF NOT EXISTS ct_idx_pool_hash_view ON pool_hash (view);");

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
    refreshMaterializedView("ct_ma_owners");
  }

  @Scheduled(cron = "0 0 * * * *")
  public void updateMinswapView() {
    refreshMaterializedView("ct_minswap_pools");
  }

  private void refreshMaterializedView(String viewName) {
    log.info("Refreshing {}", viewName);
    long start = System.currentTimeMillis();
    // readers are only kept out while a view gets its first data, there is nothing to read then
    if (materializedViews.isPopulated(viewName)) {
      jdbcTemplate.execute("REFRESH MATERIALIZED VIEW CONCURRENTLY " + viewName);
    } else {
      jdbcTemplate.execute("REFRESH MATERIALIZED VIEW " + viewName);
    }
    log.info("Refreshed {} in {} ms", viewName, System.currentTimeMillis() - start);
  }
}
