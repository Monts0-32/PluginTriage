package com.plugintriage.update;

/**
 * What an update-provider lookup found for a plugin.
 *
 * @param provider       where the data came from: {@code modrinth}, {@code spiget},
 *                       or {@code none} when no project could be matched
 * @param matchedName    the project name on the provider (may differ from the plugin name)
 * @param externalId     provider project id (Modrinth project id / Spiget resource id) for later downloads
 * @param lastUpdatedMs  when the provider last saw a release, epoch ms (null if unknown)
 * @param latestVersion  the provider's latest version string, if known
 */
public record UpdateInfo(
        String provider,
        String matchedName,
        String externalId,
        Long lastUpdatedMs,
        String latestVersion
) {
    public static UpdateInfo none() {
        return new UpdateInfo("none", null, null, null, null);
    }
}
