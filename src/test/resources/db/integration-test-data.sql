-- Fixed ids, also used by IntegrationTestBase
-- Players: 100 host, 101 joiner, 102 foe of the host
-- Map version: 100, folder test_map.v0001 (ranked)
-- Coop mission: 100, played on test_map.v0001
-- Mod: 100, version 100 with uid test-mod-uid (ranked), never played
-- Featured mods, leaderboards and licenses are inserted by the faf-db migrations

INSERT INTO login (id, login, password, email)
VALUES (100, 'host', '', 'host@example.com'),
       (101, 'joiner', '', 'joiner@example.com'),
       (102, 'foe', '', 'foe@example.com');

INSERT INTO leaderboard_rating (login_id, leaderboard_id, mean, deviation)
VALUES (100, 1, 1500, 100),
       (101, 1, 1400, 100);

INSERT INTO friends_and_foes (user_id, subject_id, status)
VALUES (100, 102, 'FOE');

INSERT INTO map (id, display_name, map_type, battle_type, license)
VALUES (100, 'Test Map', 'skirmish', 'FFA', 1);

INSERT INTO map_version (id, description, max_players, width, height, version, folder_name, ranked, map_id)
VALUES (100, 'Test map', 8, 512, 512, 1, 'test_map.v0001', 1, 100);

INSERT INTO coop_map (id, type, name, filename)
VALUES (100, 0, 'Test Mission', 'maps/test_map.v0001.zip');

INSERT INTO `mod` (id, display_name, author, license)
VALUES (100, 'Test Mod', 'author', 1);

INSERT INTO mod_version (id, uid, type, description, version, filename, ranked, mod_id)
VALUES (100, 'test-mod-uid', 'SIM', 'Test mod', 1, 'test_mod.zip', 1, 100);

INSERT INTO mod_stats (mod_id, likers, times_played)
VALUES (100, '', 0);
