package io.github.mcxz.app.modpack;

import io.github.mcxz.app.i18n.Messages;

/** Supported modpack archive formats. */
public enum ModpackFormat {
    MODRINTH_MRPACK("modpack.format.mrpack", "Modrinth (.mrpack)"),
    CURSEFORGE_ZIP("modpack.format.curseforge", "CurseForge (.zip)");

    private final String labelKey;
    private final String englishName;

    ModpackFormat(String labelKey, String englishName) {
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
