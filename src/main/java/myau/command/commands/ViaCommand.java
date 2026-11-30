package myau.command.commands;

import myau.Myau;
import myau.command.Command;
import myau.util.ChatUtil;
import myau.via.ViaHooks;
import myau.via.ViaSettings;
import myau.via.ViaUi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * .via              the global version setting and the current connection's version
 * .via auto|native  join automatically / always as plain 1.8
 * .via <version>    join every server (without its own setting) as that version, e.g. .via 1.21.4
 * .via list         the versions on offer
 * .via diag [host] [port]   the cross-version state, and how a server answers a version ping
 * .via debug on|off         log every step of the next connection (for "it does nothing" reports)
 */
public class ViaCommand extends Command {
    public ViaCommand() {
        super(new ArrayList<>(Arrays.asList("via", "version", "protocol")));
    }

    @Override
    public void runCommand(ArrayList<String> args) {
        String prefix = Myau.clientName;
        if (args.size() < 2) {
            String status = ViaUi.status();
            ChatUtil.sendFormatted(prefix + "跨版本：全局 &b" + ViaUi.globalLabel() + "&r"
                    + (status != null ? "  &e(" + status + ")&r" : ""));
            String line = ViaHooks.debugLine();
            ChatUtil.sendFormatted(prefix + "当前连接：" + (line == null ? "&71.8 原生&r" : "&a" + line.replace("BetterMyau Via: ", "") + "&r"));
            ChatUtil.sendFormatted(prefix + "&7用法：.via auto | native | <版本> | list | diag [地址] | debug on|off&r");
            return;
        }
        String arg = args.get(1).trim();
        if (arg.equalsIgnoreCase("diag")) {
            Integer port = null;
            if (args.size() > 3) {
                try {
                    port = Integer.parseInt(args.get(3).trim());
                } catch (NumberFormatException e) {
                    ChatUtil.sendFormatted(prefix + "&c端口不是数字：" + args.get(3) + "&r");
                    return;
                }
            }
            myau.via.ViaDiagCommand.run(args.size() > 2 ? args.get(2).trim() : null, port);
            return;
        }
        if (arg.equalsIgnoreCase("debug")) {
            String value = args.size() > 2 ? args.get(2).trim() : "";
            if (!value.equalsIgnoreCase("on") && !value.equalsIgnoreCase("off")) {
                ChatUtil.sendFormatted(prefix + "&7用法：.via debug on | off&r");
                return;
            }
            myau.via.ViaDiagCommand.debug(value.equalsIgnoreCase("on"));
            return;
        }
        if (arg.equalsIgnoreCase("list")) {
            int total = ViaUi.versionCount();
            if (total == 0) {
                ChatUtil.sendFormatted(prefix + "&e" + (ViaUi.status() != null ? ViaUi.status() : "暂无可选版本") + "&r");
                return;
            }
            for (Map.Entry<String, List<ViaUi.Choice>> group : ViaUi.versionGroups().entrySet()) {
                StringBuilder names = new StringBuilder();
                for (ViaUi.Choice choice : group.getValue()) {
                    if (names.length() > 0) names.append("&8, &7");
                    names.append(choice.label);
                }
                ChatUtil.sendFormatted(prefix + "&b" + group.getKey() + "&r &7" + names + "&r");
            }
            return;
        }
        String choice;
        if (arg.equalsIgnoreCase(ViaSettings.AUTO)) {
            choice = ViaSettings.AUTO;
        } else if (arg.equalsIgnoreCase(ViaSettings.NATIVE) || arg.equalsIgnoreCase("1.8") || arg.equalsIgnoreCase("1.8.9")) {
            choice = ViaSettings.NATIVE;
        } else {
            choice = ViaUi.resolve(arg);
            if (choice == null) {
                ChatUtil.sendFormatted(prefix + "&c没有这个版本：" + arg + "&r &7（.via list 查看全部）&r");
                return;
            }
        }
        ViaUi.setGlobal(choice);
        ChatUtil.sendFormatted(prefix + "跨版本：全局改为 &b" + ViaUi.label(choice) + "&r，下次连接生效");
    }
}
