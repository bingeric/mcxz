package io.github.mcxz.app.resource;

import io.github.mcxz.app.i18n.Messages;

/** Categories of Minecraft community content MCXZ can browse and install. */
public enum ResourceType {
    MOD("mod", "mods", true, "resource.type.mod"),
    MODPACK("modpack", "", true, "resource.type.modpack"),
    SHADER("shader", "shaderpacks", false, "resource.type.shader"),
    RESOURCE_PACK("resourcepack", "resourcepacks", false, "resource.type.resourcePack");

    private final String modrinthType;
    private final String folderName;
    private final boolean loaderFiltered;
    private final String labelKey;

    ResourceType(String modrinthType, String folderName, boolean loaderFiltered, String labelKey) {
        this.modrinthType = modrinthType;
        this.folderName = folderName;
        this.loaderFiltered = loaderFiltered;
        this.labelKey = labelKey;
    }

    /** Modrinth {@code project_type} facet value. */
    public String modrinthType() {
        return modrinthType;
    }

    /** Subdirectory inside a version directory or {@code .minecraft} root; empty for modpacks. */
    public String folderName() {
        return folderName;
    }

    /** Whether searching this type should narrow by mod loader (Fabric/Forge/etc.). */
    public boolean usesLoaderFilter() {
        return loaderFiltered;
    }

    public String displayName() {
        return Messages.get(labelKey);
    }

    public static ResourceType fromModrinthType(String raw) {
        if (raw == null) {
            return MOD;
        }
        for (ResourceType type : values()) {
            if (type.modrinthType.equalsIgnoreCase(raw.trim())) {
                return type;
            }
        }
        return MOD;
    }
}
