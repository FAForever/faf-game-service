package com.faforever.server.game;

import java.util.regex.Pattern;

/// Checks the map folder names hosts choose, as clients build download URLs and local paths from them.
///
/// Maps uploaded before 2020 use spaces and punctuation in their folder names (`gap of rohan.v0001`,
/// `-scmp_0283`, `close_but...v0002`), so only path separators, characters files can't be named with on Windows, URL
/// delimiters, control characters and non-ASCII characters are excluded. Without separators a name can only escape
/// the maps folder by being all dots, and Windows drops a trailing dot or space, which would make it a different
/// folder.
public final class MapNameValidator {

    static final int MAX_LENGTH = 128;
    private static final Pattern ALLOWED_CHARACTERS = Pattern.compile("[A-Za-z0-9 _.\\-&+'(),!\\[\\];`]+");

    private MapNameValidator() {}

    public static boolean isValid(String mapName) {
        return mapName.length() <= MAX_LENGTH
               && ALLOWED_CHARACTERS.matcher(mapName).matches()
               && !mapName.chars().allMatch(character -> character == '.')
               && !mapName.endsWith(".")
               && !mapName.endsWith(" ");
    }
}
