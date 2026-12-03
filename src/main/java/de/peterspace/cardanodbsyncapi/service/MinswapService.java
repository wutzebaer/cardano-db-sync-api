package de.peterspace.cardanodbsyncapi.service;

import de.peterspace.cardanodbsyncapi.dto.LiquidityPool;
import de.peterspace.cardanodbsyncapi.util.HexBytes;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Liquidity pools of Minswap, read from a materialized view that is refreshed every hour. */
@Service
@RequiredArgsConstructor
public class MinswapService {

  private final JdbcTemplate jdbcTemplate;
  private final MaterializedViews materializedViews;

  public List<LiquidityPool> getMinswapPools(String policyId, String assetName) {
    if (!materializedViews.isPopulated("ct_minswap_pools")) {
      return List.of();
    }
    String query =
        """
        select policy_a, name_a, quantity_a, policy_b, name_b, quantity_b
        from ct_minswap_pools
        where policy_a=? and name_a=?
        """;
    return jdbcTemplate.query(
        query,
        (rs, rowNum) ->
            new LiquidityPool(
                HexBytes.encode(rs.getBytes("policy_a")),
                HexBytes.encode(rs.getBytes("name_a")),
                rs.getLong("quantity_a"),
                HexBytes.encode(rs.getBytes("policy_b")),
                HexBytes.encode(rs.getBytes("name_b")),
                rs.getLong("quantity_b")),
        HexBytes.decode(policyId),
        HexBytes.decode(assetName));
  }
}
