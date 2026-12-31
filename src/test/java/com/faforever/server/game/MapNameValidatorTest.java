package com.faforever.server.game;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapNameValidatorTest {

    /// Folder names of maps in the vault, including the legacy ones uploaded before names were restricted.
    static final List<String> VAULT_MAP_NAMES = List.of(
            "scmp_007",
            "canis3v3.v0001",
            "6-icelands_v5.v0001",
            "neroxis_map_generator_1.12.0_mfrwk3dbon2gk_aiea",
            "gap of rohan.v0001",
            "12 the pass",
            " center.v0001",
            "-scmp_0283",
            "++ crazy ++.v0001",
            "voodoo desert  v2",
            "close_but...v0002",
            "lake_battle..v0001",
            "duel._the_good,_the_bad_and_the_ugly..v0001",
            "survival_mayhem&bo_3d_v1.v0001",
            "astro_crater_revolution.v2_(so_adaptive).v0001",
            "5iver_survival_land_[oxtreme].v0009",
            "flat_ordor's_version.v0001",
            "this_is_sparta!.v0001",
            "kj;l;lkj.v0001",
            "wreckless saton`s clutch.v0001",
            "SCMP_007",
            "fafnetwork_dual_gap_adapt_mex_v7____________________________________________________.v0001");

    static final List<String> INVALID_MAP_NAMES = List.of(
            "",
            ".",
            "..",
            "...",
            "../scmp_007",
            "..\\..\\startup\\evil",
            "maps/scmp_007",
            "c:scmp_007",
            "scmp_007%2f..",
            "scmp_007#fragment",
            "scmp_007?query",
            "scmp_007\"",
            "scmp_007<>|*",
            "scmp_007\t",
            "scmp_007\u0000",
            "scmp_007\r\nforged log line",
            "scmp_007.",
            "scmp_007 ",
            "r" + Character.toString(0xE9) + Character.toString(0xE9) + "ducation.v0001",
            "scmp" + Character.toString(0x202E) + "700_",
            Character.toString(0xFF0E).repeat(2),
            "a".repeat(MapNameValidator.MAX_LENGTH + 1));

    @ParameterizedTest
    @FieldSource("VAULT_MAP_NAMES")
    void testVaultMapNamesAreValid(String mapName) {
        assertTrue(MapNameValidator.isValid(mapName));
    }

    @ParameterizedTest
    @FieldSource("INVALID_MAP_NAMES")
    void testInvalidMapNamesAreRejected(String mapName) {
        assertFalse(MapNameValidator.isValid(mapName));
    }
}
