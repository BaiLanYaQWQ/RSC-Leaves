// This file is licensed under the MIT license.
package org.leavesmc.leaves.plugin;

import org.jspecify.annotations.NullMarked;

import java.util.Set;

@NullMarked
public interface FeatureManager {
    Set<String> getAvailableFeatures();

    boolean isFeatureAvailable(String feature);
}
