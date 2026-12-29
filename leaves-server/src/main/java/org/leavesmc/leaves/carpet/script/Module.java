// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script;

/** Source text only; the command host controls all access to local .sc and .scl files. */
public record Module(String name, String code, boolean library) {}
