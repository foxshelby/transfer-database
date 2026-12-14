package io.github.foxshelby.transferdb;

import io.github.foxshelby.transferdb.util.TablePatterns;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shard tables are selected by name globs before any query runs. */
class TablePatternsTest {

    @Test
    void matchesSuffixWildcard() {
        assertTrue(TablePatterns.matches("bfc_forecast_plan_real_rain_tx", "*_tx"));
        assertFalse(TablePatterns.matches("bfc_forecast_plan_real_rain_qtj", "*_tx"));
        assertTrue(TablePatterns.matches("hri_partition_forecast_rain_obs_hour_pyj", "hri_*_pyj"));
    }

    @Test
    void matchesWholeNameWhenNoWildcard() {
        assertTrue(TablePatterns.matches("users", "users"));
        assertFalse(TablePatterns.matches("users_old", "users"));
    }

    @Test
    void matchingIsCaseInsensitive() {
        assertTrue(TablePatterns.matches("BFC_Plan_TX", "*_tx"));
    }

    @Test
    void questionMarkMatchesOneCharacter() {
        assertTrue(TablePatterns.matches("t_qtj", "t_qt?"));
        assertFalse(TablePatterns.matches("t_qtjj", "t_qt?"));
    }

    @Test
    void literalRegexCharactersAreNotSpecial() {
        // A dot must not behave as "any character".
        assertTrue(TablePatterns.matches("a.b", "a.b"));
        assertFalse(TablePatterns.matches("axb", "a.b"));
    }

    @Test
    void matchesAnySkipsBlankPatterns() {
        assertFalse(TablePatterns.matchesAny("users", List.of()));
        assertFalse(TablePatterns.matchesAny("users", List.of("  ")));
        assertTrue(TablePatterns.matchesAny("users", List.of("  ", "*s")));
    }

    @Test
    void splitsCommaSeparatedPatterns() {
        assertEquals(List.of("*_qtj", "*_tx"), TablePatterns.split(" *_qtj, *_tx ,"));
        assertTrue(TablePatterns.split(null).isEmpty());
        assertTrue(TablePatterns.split("  ").isEmpty());
    }

    @Test
    void exclusionHonoursBangException() {
        List<String> patterns = List.of("*_plan_*", "!*_scmsh");

        assertTrue(TablePatterns.excluded("bfc_forecast_plan_dot_result_qtj", patterns));
        // 同时含 _plan_ 和 _scmsh 的分表必须保留
        assertFalse(TablePatterns.excluded("bfc_forecast_plan_control_point_scmsh", patterns));
        assertFalse(TablePatterns.excluded("bfc_base_cal_dot", patterns));
    }

    @Test
    void exceptionWinsRegardlessOfOrder() {
        assertFalse(TablePatterns.excluded("x_scmsh", List.of("!*_scmsh", "*_plan_*", "*_scmsh")));
    }

    @Test
    void emptyExclusionListExcludesNothing() {
        assertFalse(TablePatterns.excluded("anything", List.of()));
    }
}
