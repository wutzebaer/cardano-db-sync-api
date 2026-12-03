package de.peterspace.cardanodbsyncapi.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The materialized views this application keeps in the database of db-sync. */
@Component
@RequiredArgsConstructor
public class MaterializedViews {

  private final JdbcTemplate jdbcTemplate;

  /** A view is created without data and has none until its first refresh, which can take long. */
  public boolean isPopulated(String viewName) {
    Boolean populated =
        jdbcTemplate.queryForObject(
            "select relispopulated from pg_class where relname = ?", Boolean.class, viewName);
    return Boolean.TRUE.equals(populated);
  }
}
