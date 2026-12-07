package io.github.mcxz.app.resource;

import io.github.mcxz.app.i18n.Messages;

/** Supported community content platforms. */
public enum PlatformId {
    MODRINTH("platform.modrinth", "Modrinth"),
    CURSEFORGE("platform.curseforge", "CurseForge");

    private final String labelKey;
    private final String englishName;

    PlatformId(String labelKey, String englishName) {
        this.labelKey = labelKey;
        this.englishName = englishName;
    }

    public String displayName() {
        return Messages.get(labelKey);
    }

    public String englishName() {
        return englishName;
    }
}
