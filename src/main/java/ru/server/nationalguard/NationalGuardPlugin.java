package ru.server.nationalguard;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class NationalGuardPlugin extends JavaPlugin
        implements CommandExecutor, Listener {

    private final Map<UUID, TrackedGuardBook> trackedBooks =
            new HashMap<>();

    private final Map<UUID, ItemStack> pendingBooks =
            new HashMap<>();

    private long pluginTick = 0L;

    private static class TrackedGuardBook {
        private final Item item;
        private final UUID ownerId;
        private final ItemStack savedBook;
        private long nextReturnTick;

        private TrackedGuardBook(
                Item item,
                UUID ownerId,
                ItemStack savedBook,
                long nextReturnTick
        ) {
            this.item = item;
            this.ownerId = ownerId;
            this.savedBook = savedBook;
            this.nextReturnTick = nextReturnTick;
        }
    }

    @Override
    public void onEnable() {
        getCommand("guard").setExecutor(this);
        getCommand("unguard").setExecutor(this);
        getCommand("end").setExecutor(this);
        getCommand("dend").setExecutor(this);
        getCommand("pref").setExecutor(this);

        Bukkit.getPluginManager().registerEvents(this, this);

        // LuckPerms получает время на загрузку.
        Bukkit.getScheduler().runTaskLater(
                this,
                this::setupGuardGroup,
                40L
        );

        // Проверяем выброшенные удостоверения каждый игровой тик.
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            pluginTick++;
            checkTrackedBooks();
        }, 1L, 1L);

        getLogger().info("NationalGuard включён.");
    }

    private void setupGuardGroup() {
        // Если группа уже существует, LuckPerms оставит существующую группу.
        runConsole("lp creategroup guard");

        // EssentialsX: команды наказаний.
        runConsole("lp group guard permission set essentials.mute true");
        runConsole("lp group guard permission set essentials.ban true");

        // WorldGuard: широкие права на регионы.
        // Проверьте их на тестовом сервере перед выдачей гвардии.
        runConsole("lp group guard permission set worldguard.region.* true");

        // CoreProtect: проверка истории блоков через /co i.
        runConsole("lp group guard permission set coreprotect.inspect true");

        // Права этого плагина.
        runConsole("lp group guard permission set nationalguard.end true");
        runConsole("lp group guard permission set nationalguard.prefix true");
        runConsole("lp group guard permission set nationalguard.rules true");
        runConsole("lp group guard permission set nationalguard.guard true");
    }

    private void runConsole(String command) {
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
    }

    private boolean validName(String name) {
        return name != null && name.matches("[A-Za-z0-9_]{1,16}");
    }

    private boolean checkPermission(
            CommandSender sender,
            String permission
    ) {
        if (sender.hasPermission(permission)) {
            return true;
        }

        sender.sendMessage(
                ChatColor.RED + "У тебя нет прав на эту команду."
        );
        return false;
    }

    @Override
    public boolean onCommand(
            CommandSender sender,
            Command command,
            String label,
            String[] args
    ) {
        String cmd = command.getName().toLowerCase(Locale.ROOT);

        if (cmd.equals("guard") || cmd.equals("unguard")) {
            return handleGuardCommand(sender, cmd, args);
        }

        if (cmd.equals("end") || cmd.equals("dend")) {
            return handleEndCommand(sender, cmd, args);
        }

        if (cmd.equals("pref")) {
            return handlePrefixCommand(sender, args);
        }

        return false;
    }

    private boolean handleGuardCommand(
            CommandSender sender,
            String cmd,
            String[] args
    ) {
        if (cmd.equals("guard")
                && args.length == 1
                && args[0].equalsIgnoreCase("rules")) {
            if (!checkPermission(sender, "nationalguard.rules")) {
                return true;
            }

            sendRules(sender);
            return true;
        }

        if (cmd.equals("guard")
                && args.length == 1
                && (args[0].equalsIgnoreCase("commands")
                || args[0].equalsIgnoreCase("help"))) {
            if (!checkPermission(sender, "nationalguard.guard")) {
                return true;
            }

            sendGuardCommands(sender);
            return true;
        }

        if (cmd.equals("guard")
                && args.length == 1
                && args[0].equalsIgnoreCase("info")) {
            if (!checkPermission(sender, "nationalguard.guard")) {
                return true;
            }

            sendGuardInfo(sender);
            return true;
        }

        // Назначать и снимать гвардию может администрация.
        if (!checkPermission(sender, "nationalguard.manage")) {
            return true;
        }

        if (args.length != 1 || !validName(args[0])) {
            sender.sendMessage(
                    ChatColor.YELLOW + "Использование: /"
                            + cmd + " <ник>"
            );
            return true;
        }

        String playerName = args[0];

        if (cmd.equals("guard")) {
            runConsole(
                    "lp user " + playerName + " parent add guard"
            );

            Player target = Bukkit.getPlayerExact(playerName);
            if (target != null) {
                giveGuardBook(target);
            }

            sender.sendMessage(
                    ChatColor.GREEN + playerName
                            + " добавлен в гвардию."
            );
        } else {
            runConsole(
                    "lp user " + playerName + " parent remove guard"
            );

            Player target = Bukkit.getPlayerExact(playerName);
            if (target != null) {
                removeGuardBooks(target);
            }

            pendingBooks.remove(
                    Bukkit.getOfflinePlayer(playerName).getUniqueId()
            );

            sender.sendMessage(
                    ChatColor.GREEN + playerName
                            + " снят с гвардии."
            );
        }

        return true;
    }

    private void sendRules(CommandSender sender) {
        sender.sendMessage(
                ChatColor.DARK_GRAY + ""
                        + ChatColor.STRIKETHROUGH
                        + "--------------------------------"
        );
        sender.sendMessage(
                ChatColor.GOLD + "       ★ ПРАВИЛА ГВАРДИИ ★"
        );
        sender.sendMessage("");
        sender.sendMessage(
                ChatColor.GRAY + "Национальная гвардия служит"
        );
        sender.sendMessage(
                ChatColor.GRAY + "и подчиняется Риму."
        );
        sender.sendMessage("");
        sender.sendMessage(
                ChatColor.AQUA + "КОГДА МОЖНО ВЫДАТЬ МУТ:"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "1. " + ChatColor.WHITE
                        + "За разжигание национальной розни."
        );
        sender.sendMessage(
                ChatColor.YELLOW + "2. " + ChatColor.WHITE
                        + "За оскорбление родителей."
        );
        sender.sendMessage(
                ChatColor.YELLOW + "3. " + ChatColor.WHITE
                        + "За спам."
        );
        sender.sendMessage("");
        sender.sendMessage(
                ChatColor.RED + "КОГДА МОЖНО ЗАБАНИТЬ:"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "1. " + ChatColor.WHITE
                        + "За использование читов."
        );
        sender.sendMessage(
                ChatColor.YELLOW + "2. " + ChatColor.WHITE
                        + "За убийство игроков, кроме Тора и Бутчера."
        );
        sender.sendMessage(
                ChatColor.YELLOW + "3. " + ChatColor.WHITE
                        + "За багоюз."
        );
        sender.sendMessage("");
        sender.sendMessage(
                ChatColor.GRAY + "Не используй полномочия в личных целях."
        );
        sender.sendMessage(
                ChatColor.GRAY + "При сомнениях обратись к администрации."
        );
        sender.sendMessage(
                ChatColor.DARK_GRAY + ""
                        + ChatColor.STRIKETHROUGH
                        + "--------------------------------"
        );
    }

    private void sendGuardCommands(CommandSender sender) {
        sender.sendMessage(
                ChatColor.DARK_GRAY + ""
                        + ChatColor.STRIKETHROUGH
                        + "--------------------------------"
        );
        sender.sendMessage(
                ChatColor.GOLD + "       ★ КОМАНДЫ ГВАРДИИ ★"
        );
        sender.sendMessage("");

        sender.sendMessage(
                ChatColor.YELLOW + "/guard rules"
                        + ChatColor.GRAY + " — правила гвардии"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "/guard info"
                        + ChatColor.GRAY + " — информация о службе"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "/guard commands"
                        + ChatColor.GRAY + " — список команд"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "/end <ник>"
                        + ChatColor.GRAY + " — выдать доступ в Энд"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "/dend <ник>"
                        + ChatColor.GRAY + " — забрать доступ в Энд"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "/pref <ник> <префикс>"
                        + ChatColor.GRAY + " — установить префикс"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "/mute <ник> <время> <причина>"
                        + ChatColor.GRAY + " — замутить игрока"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "/ban <ник>"
                        + ChatColor.GRAY + " — забанить игрока"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "/co i"
                        + ChatColor.GRAY + " — проверить историю блоков"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "/rg"
                        + ChatColor.GRAY + " — команды регионов WorldGuard"
        );

        sender.sendMessage("");
        sender.sendMessage(
                ChatColor.GRAY + "Только для администрации:"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "/guard <ник>"
                        + ChatColor.GRAY + " — назначить гвардейцем"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "/unguard <ник>"
                        + ChatColor.GRAY + " — снять с гвардии"
        );
        sender.sendMessage(
                ChatColor.DARK_GRAY + ""
                        + ChatColor.STRIKETHROUGH
                        + "--------------------------------"
        );
    }

    private void sendGuardInfo(CommandSender sender) {
        sender.sendMessage(
                ChatColor.DARK_GRAY + ""
                        + ChatColor.STRIKETHROUGH
                        + "--------------------------------"
        );
        sender.sendMessage(
                ChatColor.GOLD + "       ★ НАЦИОНАЛЬНАЯ ГВАРДИЯ ★"
        );
        sender.sendMessage("");
        sender.sendMessage(
                ChatColor.WHITE + "Ты гвардеец. Ты поклялся в верности "
                        + ChatColor.GOLD + "Риму"
                        + ChatColor.WHITE + " и серверу."
        );
        sender.sendMessage(
                ChatColor.GRAY + "Тебе доверены полномочия гвардии:"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "• " + ChatColor.WHITE
                        + "мутить и банить нарушителей;"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "• " + ChatColor.WHITE
                        + "выдавать доступ в Энд;"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "• " + ChatColor.WHITE
                        + "работать с регионами;"
        );
        sender.sendMessage(
                ChatColor.YELLOW + "• " + ChatColor.WHITE
                        + "выдавать префиксы и пользоваться /co i."
        );
        sender.sendMessage("");
        sender.sendMessage(
                ChatColor.AQUA + "Ты админ в каком-то роде, "
                        + "но это не заменяет права администратора."
        );
        sender.sendMessage(
                ChatColor.GREEN + "Удачи тебе. Служи серверу!"
        );
        sender.sendMessage(
                ChatColor.DARK_GRAY + ""
                        + ChatColor.STRIKETHROUGH
                        + "--------------------------------"
        );
    }

    private boolean handleEndCommand(
            CommandSender sender,
            String cmd,
            String[] args
    ) {
        if (!checkPermission(sender, "nationalguard.end")) {
            return true;
        }

        if (args.length != 1 || !validName(args[0])) {
            sender.sendMessage(
                    ChatColor.YELLOW + "Использование: /"
                            + cmd + " <ник>"
            );
            return true;
        }

        String playerName = args[0];

        if (cmd.equals("end")) {
            runConsole(
                    "rg addmember -w world_the_end __global__ -n "
                            + playerName
            );
            sender.sendMessage(
                    ChatColor.GREEN + "Запрос на выдачу доступа в Энд "
                            + "выполнен для " + playerName + "."
            );
        } else {
            runConsole(
                    "rg removemember -w world_the_end __global__ -n "
                            + playerName
            );
            sender.sendMessage(
                    ChatColor.GREEN + "Запрос на снятие доступа в Энд "
                            + "выполнен для " + playerName + "."
            );
        }

        return true;
    }

    private boolean handlePrefixCommand(
            CommandSender sender,
            String[] args
    ) {
        if (!checkPermission(sender, "nationalguard.prefix")) {
            return true;
        }

        if (args.length < 2 || !validName(args[0])) {
            sender.sendMessage(
                    ChatColor.YELLOW
                            + "Использование: /pref <ник> <префикс>"
            );
            sender.sendMessage(
                    ChatColor.GRAY
                            + "Пример: /pref denisrad4 &c[Adminius]"
            );
            return true;
        }

        String playerName = args[0];
        StringBuilder prefixBuilder = new StringBuilder();

        for (int i = 1; i < args.length; i++) {
            if (i > 1) {
                prefixBuilder.append(" ");
            }
            prefixBuilder.append(args[i]);
        }

        String prefix = prefixBuilder.toString();

        if (prefix.length() > 64
                || prefix.contains("\n")
                || prefix.contains("\r")
                || prefix.contains(";")) {
            sender.sendMessage(
                    ChatColor.RED
                            + "Префикс слишком длинный или содержит "
                            + "недопустимые символы."
            );
            return true;
        }

        // Пример: /pref Ник &c[Adminius]
        runConsole(
                "lp user " + playerName
                        + " meta setprefix 100 " + prefix
        );

        sender.sendMessage(
                ChatColor.GREEN + "Префикс установлен для "
                        + playerName + "."
        );
        return true;
    }

    private void giveGuardBook(Player player) {
        if (hasGuardBookInInventory(player)) {
            return;
        }

        if (hasTrackedBook(player.getUniqueId())) {
            return;
        }

        ItemStack book = new ItemStack(Material.WRITTEN_BOOK, 1);
        BookMeta meta = (BookMeta) book.getItemMeta();

        meta.setTitle(ChatColor.GOLD + "Удостоверение гвардейца");
        meta.setAuthor("228Chlik");

        List<String> pages = Arrays.asList(
                ChatColor.DARK_BLUE + "УДОСТОВЕРЕНИЕ\n"
                        + ChatColor.BLACK + "НАЦИОНАЛЬНОЙ ГВАРДИИ\n\n"
                        + ChatColor.GRAY + "Подтверждается, что\n"
                        + ChatColor.DARK_RED + player.getName()
                        + ChatColor.BLACK + "\nофициально состоит "
                        + "в Национальной гвардии.",

                ChatColor.BLACK + "Я, " + ChatColor.GOLD + "228Chlik"
                        + ChatColor.BLACK + ", подтверждаю статус "
                        + ChatColor.DARK_RED + player.getName()
                        + ChatColor.BLACK + " как гвардейца.\n\n"
                        + "Национальная гвардия служит "
                        + "и подчиняется Риму.",

                ChatColor.BLACK + "Полномочия по правилам сервера:\n"
                        + "- мут и бан игроков;\n"
                        + "- проверка истории блоков;\n"
                        + "- работа с регионами;\n"
                        + "- выдача префиксов без предварительного "
                        + "уведомления администрации.",

                ChatColor.BLACK + "Доступна команда CoreProtect "
                        + "/co i.\n\n"
                        + ChatColor.GRAY + "Права на создание городов "
                        + "зависят от установленного на сервере "
                        + "плагина городов."
        );

        meta.setPages(pages);
        book.setItemMeta(meta);

        if (player.getInventory().firstEmpty() == -1) {
            Item dropped = player.getWorld().dropItemNaturally(
                    player.getLocation(),
                    book
            );
            trackBook(dropped, player, book);
        } else {
            player.getInventory().addItem(book);
        }
    }

    private boolean isGuardBook(ItemStack item) {
        if (item == null || item.getType() != Material.WRITTEN_BOOK) {
            return false;
        }

        if (!(item.getItemMeta() instanceof BookMeta)) {
            return false;
        }

        BookMeta meta = (BookMeta) item.getItemMeta();

        return meta.hasTitle()
                && (ChatColor.GOLD + "Удостоверение гвардейца")
                        .equals(meta.getTitle())
                && meta.hasAuthor()
                && "228Chlik".equals(meta.getAuthor());
    }

    private boolean hasGuardBookInInventory(Player player) {
        for (ItemStack item : player.getInventory().getConte
