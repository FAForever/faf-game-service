-- Every table the test data or the application writes to. The migrations' own rows (featured mods, leaderboards,
-- licenses) are left alone.
SET
FOREIGN_KEY_CHECKS = 0;

DELETE
FROM coop_leaderboard;
DELETE
FROM coop_map;
DELETE
FROM game_join_log;
DELETE
FROM teamkills;
DELETE
FROM game_desync;
DELETE
FROM game_player_stats;
DELETE
FROM game_stats;
DELETE
FROM friends_and_foes;
DELETE
FROM leaderboard_rating;
DELETE
FROM map_version;
DELETE
FROM map;
DELETE
FROM mod_stats;
DELETE
FROM mod_version;
DELETE
FROM `mod`;
DELETE
FROM login;

SET
FOREIGN_KEY_CHECKS = 1;
