"""Use a disposable offline loopback 26.3 server with OP CarpetTester and en_us.
Set config/carpetorgaddition/carpet-org-addition.json to
{"player_action_max_sorting_items":2,"custom_command_name":{"playerAction":["playerAction","pa"],"mail":"parcel","navigate":["navigate","nav"]}}
Run from the checkout root using python3 -B -u notes/testplugin/compat_fake_org_wire.py PORT.
"""
import os

import compat_fake_shadow as wire


check = wire.check
wire.op = wire.login(wire.admin)
try:
    check("carpet commandCustomCommandPermissionLevel ops", "commandCustomCommandPermissionLevel")
    try:
        if os.getenv("COMPAT_ORG_PERMISSION_FIXTURE"):
            check("customCommandPermissionLevel list", "playerAction: 3", "playerManager: 1", "playerNoNetherPortalTeleport: 4")
            check('customCommandPermissionLevel remove "carpet:playernonetherportalteleport"', "playerNoNetherPortalTeleport", after_save=True)
        check('customCommandPermissionLevel set "carpet:pa" 2', "playerAction", after_save=True)
        check("customCommandPermissionLevel list", "playerAction: 2")
        check('customCommandPermissionLevel remove "minecraft:playerAction"', "playerAction", after_save=True)
        assert b"playerAction: " not in check("customCommandPermissionLevel list")
        check('customCommandPermissionLevel set "carpet:customCommandPermissionLevel" 0', "cannot modify")
    finally:
        check("carpet commandCustomCommandPermissionLevel false", "commandCustomCommandPermissionLevel")
    print("PASS Org aliases and namespaces share one permission override, including self-protection")
    check("player OrgProbe spawn", "OrgProbe spawned")
    check("carpet:pa OrgProbe craft one oak_log", "craft_inventory")
    check("minecraft:pa OrgProbe info", "is crafting")
    check("playerAction OrgProbe info", "carpet-org-addition.command.playerAction.craft.info", "is crafting")
    check("carpet language zh_cn", "zh_cn")
    check("pa OrgProbe info", "正在合成")
    check("carpet language en_us", "en_us")
    check("pa OrgProbe sorting oak_log or oak_planks at 1 2 3 4 5 6", "sorting")
    check("pa OrgProbe sorting oak_log or oak_planks or stone at 1 2 3 4 5 6", "command.")
    check("pa OrgProbe stop", "OrgProbe stop")
    check("carpet language zh_tw", "zh_tw")
    check("pa OrgProbe info", "沒有任何動作")
    print("PASS Org action aliases, field limits and localized action info")
finally:
    check("carpet language en_us", "en_us")
    check("player OrgProbe kill")
    wire.close(wire.op)
