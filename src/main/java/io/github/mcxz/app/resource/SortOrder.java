package io.github.mcxz.app.resource;

import io.github.mcxz.app.i18n.Messages;

/** Ordering for community resource search results. */
public enum SortOrder {
    RELEVANCE("relevance", "resource.sort.relevance"),
    DOWNLOADS("downloads", "resource.sort.downloads"),
    UPDATED("updated", "resource.sort.updated"),
    NEWEST("newest", "resource.sort.newest");

    private final String modrinthIndex;
    private final String labelKey;

    SortOrder(String modrinthIndex, String labelKey) {
        this.modrinthIndex = modrinthIndex;
        this.labelKey = labelKey;
    }

    public String modrinthIndex() {
        return modrinthIndex;
    }

    public String displayName() {
        return Messages.get(labelKey);
    }
}
