package org.leavesmc.leaves.config;

import org.jspecify.annotations.NullMarked;

@NullMarked
public interface LeavesConfigProvider {

    LeavesConfigValue getConfig(String configNode);

    void setConfig(String configNode, LeavesConfigValue value);
}
