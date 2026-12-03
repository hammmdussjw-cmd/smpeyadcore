package com.smpeyadcore;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.milkbowl.vault.economy.Economy;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.World;
import org.bukkit.block.ShulkerBox;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

public final class SmpEyadCorePlugin extends JavaPlugin implements Listener {

    private static SmpEyadCorePlugin instance;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();

    private File worthFile;
    private FileConfiguration worthConfig;

    private File playersFile;
    private FileConfiguration playersConfig;

    private final Map<Material, Double> sellWorthMap = new ConcurrentHashMap<>();
    private final Map<UUID, Long> activeWarmups = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> warmupTasks = new ConcurrentHashMap<>();
    private final Map<UUID, PendingTpa> tpaRequests = new ConcurrentHashMap<>();
    private final Map<UUID, Long> rtpCooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, Long> afkRewardTimers = new ConcurrentHashMap<>();
    private final Set<UUID> afkPlayers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> frozenPlayers = ConcurrentHashMap.newKeySet();

    private final Map<String, KitData> kits = new LinkedHashMap<>();
    private final Map<UUID, Map<String, Long>> kitCooldowns = new ConcurrentHashMap<>();

    private Economy vaultEconomy;
    private int keyallRemainingSeconds = 900;
    private BukkitTask mainTickerTask;

    public static SmpEyadCorePlugin getInstance() {
        return instance;
    }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        initDataFiles();
        loadWorthPrices();
        loadDefaultKits();
        setupVaultEconomy();

        this.keyallRemainingSeconds = Math.max(10, getConfig().getInt("keyall.remaining-seconds", 900));

        getServer().getPluginManager().registerEvents(this, this);
        registerAllCommands();
        startMainTicker();

        getLogger().info("smpeyadcore enabled for Paper 1.21.11");
    }

    @Override
    public void onDisable() {
        if (mainTickerTask != null) {
            mainTickerTask.cancel();
        }
        warmupTasks.values().forEach(BukkitTask::cancel);
        saveAllData();
        getLogger().info("smpeyadcore disabled cleanly.");
    }

    private void initDataFiles() {
        worthFile = new File(getDataFolder(), "worth.yml");
        if (!worthFile.exists()) {
            try {
                getDataFolder().mkdirs();
                worthFile.createNewFile();
            } catch (IOException e) {
                getLogger().warning("Failed to create worth.yml: " + e.getMessage());
            }
        }
        worthConfig = YamlConfiguration.loadConfiguration(worthFile);

        playersFile = new File(getDataFolder(), "players.yml");
        if (!playersFile.exists()) {
            try {
                getDataFolder().mkdirs();
                playersFile.createNewFile();
            } catch (IOException e) {
                getLogger().warning("Failed to create players.yml: " + e.getMessage());
            }
        }
        playersConfig = YamlConfiguration.loadConfiguration(playersFile);
    }

    private void saveAllData() {
        try {
            worthConfig.save(worthFile);
            playersConfig.save(playersFile);
        } catch (IOException e) {
            getLogger().warning("Failed to save data files: " + e.getMessage());
        }
    }

    private void loadWorthPrices() {
        sellWorthMap.clear();
        if (worthConfig.isConfigurationSection("prices")) {
            for (String key : worthConfig.getConfigurationSection("prices").getKeys(false)) {
                Material mat = Material.matchMaterial(key.toUpperCase(Locale.ROOT));
                if (mat != null) {
                    sellWorthMap.put(mat, worthConfig.getDouble("prices." + key, 0.0));
                }
            }
        }
        if (sellWorthMap.isEmpty()) {
            setSellWorth(Material.DIAMOND, 10000.0);
            setSellWorth(Material.STICK, 10.67);
            setSellWorth(Material.EMERALD, 250.0);
            setSellWorth(Material.GOLD_INGOT, 50.0);
            setSellWorth(Material.IRON_INGOT, 20.0);
        }
    }

    public void setSellWorth(Material material, double price) {
        if (material == null || material.isAir()) return;
        double sanitized = Math.max(0.0, price);
        sellWorthMap.put(material, sanitized);
        worthConfig.set("prices." + material.name(), sanitized);
        try {
            worthConfig.save(worthFile);
        } catch (IOException e) {
            getLogger().warning("Could not save worth.yml: " + e.getMessage());
        }
    }

    public double getSellWorth(Material material) {
        if (material == null || material.isAir()) return 0.0;
        return sellWorthMap.getOrDefault(material, 0.0);
    }

    public double calculateItemSellValue(ItemStack item) {
        if (item == null || item.getType().isAir() || item.getAmount() <= 0) return 0.0;
        double total = getSellWorth(item.getType()) * item.getAmount();
        if (item.getItemMeta() instanceof BlockStateMeta bsm && bsm.getBlockState() instanceof ShulkerBox shulker) {
            for (ItemStack content : shulker.getInventory().getContents()) {
                if (content != null && !content.getType().isAir()) {
                    total += calculateItemSellValue(content);
                }
            }
        }
        return total;
    }

    public double parsePriceShorthand(String raw) {
        if (raw == null || raw.isBlank()) return -1.0;
        String cleaned = raw.trim().toLowerCase(Locale.ROOT).replace(",", "").replace("$", "");
        double multiplier = 1.0;
        if (cleaned.endsWith("k")) {
            multiplier = 1_000.0;
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        } else if (cleaned.endsWith("m")) {
            multiplier = 1_000_000.0;
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        } else if (cleaned.endsWith("b")) {
            multiplier = 1_000_000_000.0;
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        try {
            double value = Double.parseDouble(cleaned);
            if (Double.isNaN(value) || Double.isInfinite(value) || value < 0) return -1.0;
            return value * multiplier;
        } catch (NumberFormatException e) {
            return -1.0;
        }
    }

    public String formatMoney(double amount) {
        return String.format(Locale.US, "%.2f", amount);
    }

    public String formatKeyallTimer() {
        int mins = Math.max(0, keyallRemainingSeconds) / 60;
        int secs = Math.max(0, keyallRemainingSeconds) % 60;
        return String.format(Locale.US, "%02d:%02d", mins, secs);
    }

    private void loadDefaultKits() {
        kits.put("starter", new KitData(
                "starter",
                "default",
                Material.WOODEN_SWORD,
                60,
                List.of(new ItemStack(Material.BREAD, 16), new ItemStack(Material.TORCH, 16))
        ));
        kits.put("vip", new KitData(
                "vip",
                "vip",
                Material.DIAMOND_SWORD,
                3600,
                List.of(new ItemStack(Material.DIAMOND, 4), new ItemStack(Material.GOLDEN_APPLE, 3))
        ));
    }

    private void setupVaultEconomy() {
        if (getServer().getPluginManager().getPlugin("Vault") == null) return;
        RegisteredServiceProvider<Economy> rsp = getServer().getServicesManager().getRegistration(Economy.class);
        if (rsp != null) {
            vaultEconomy = rsp.getProvider();
        }
    }

    public void giveMoney(Player player, double amount) {
        if (amount <= 0) return;
        if (vaultEconomy != null) {
            vaultEconomy.depositPlayer(player, amount);
        } else {
            double cur = playersConfig.getDouble("players." + player.getUniqueId() + ".balance", 0.0);
            playersConfig.set("players." + player.getUniqueId() + ".balance", cur + amount);
        }
    }

    public double getBalance(Player player) {
        if (vaultEconomy != null) {
            return vaultEconomy.getBalance(player);
        }
        return playersConfig.getDouble("players." + player.getUniqueId() + ".balance", 0.0);
    }

    private void startMainTicker() {
        mainTickerTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (getConfig().getBoolean("keyall.enabled", true) && getConfig().getBoolean("features.key-all", true)) {
                keyallRemainingSeconds--;
                if (keyallRemainingSeconds <= 0) {
                    executeKeyAllDrop();
                    int everyMin = Math.max(1, getConfig().getInt("keyall.every-minutes", 15));
                    keyallRemainingSeconds = everyMin * 60;
                }
            }

            for (Player player : Bukkit.getOnlinePlayers()) {
                if (afkPlayers.contains(player.getUniqueId())) {
                    long nextTime = afkRewardTimers.getOrDefault(player.getUniqueId(), System.currentTimeMillis() + 60_000L);
                    long leftSec = Math.max(0L, (nextTime - System.currentTimeMillis()) / 1000L);
                    player.sendActionBar(miniMessage.deserialize("<gold>AFK Next reward in <yellow>" + leftSec + "s"));
                    if (leftSec <= 0L) {
                        int interval = Math.max(10, getConfig().getInt("afk.reward-interval-seconds", 60));
                        int shards = Math.max(1, getConfig().getInt("afk.shard-reward", 1));
                        int curShards = playersConfig.getInt("players." + player.getUniqueId() + ".shards", 0);
                        playersConfig.set("players." + player.getUniqueId() + ".shards", curShards + shards);
                        afkRewardTimers.put(player.getUniqueId(), System.currentTimeMillis() + (interval * 1000L));
                        player.sendMessage(miniMessage.deserialize("<light_purple>+" + shards + " Shard <gray>received from AFK zone!"));
                    }
                }
            }
        }, 20L, 20L);
    }

    public void executeKeyAllDrop() {
        String crateName = getConfig().getString("keyall.crate-name", "common");
        int keysAmount = Math.max(1, getConfig().getInt("keyall.keys-each-time", 1));
        for (Player p : Bukkit.getOnlinePlayers()) {
            int curKeys = playersConfig.getInt("players." + p.getUniqueId() + ".keys." + crateName.toLowerCase(Locale.ROOT), 0);
            playersConfig.set("players." + p.getUniqueId() + ".keys." + crateName.toLowerCase(Locale.ROOT), curKeys + keysAmount);
            p.sendMessage(miniMessage.deserialize("<gold><bold>KEYALL!</bold> <yellow>You received <white>" + keysAmount + "x <aqua>" + crateName + " <yellow>key(s)!"));
        }
    }

    public void startTeleportWithWarmup(Player player, Location destination, String label) {
        cancelWarmup(player, false);
        int warmupSec = Math.max(1, getConfig().getInt("teleport.warmup-seconds", 5));
        activeWarmups.put(player.getUniqueId(), System.currentTimeMillis() + warmupSec * 1000L);

        BukkitTask task = Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            int remaining = warmupSec;

            @Override
            public void run() {
                if (!player.isOnline() || !activeWarmups.containsKey(player.getUniqueId())) {
                    cancelWarmup(player, false);
                    return;
                }
                if (remaining > 0) {
                    player.sendActionBar(miniMessage.deserialize("<yellow>Teleporting to <gold>" + label + " <yellow>in <red>" + remaining + "s<yellow>... Don't move!"));
                    remaining--;
                } else {
                    activeWarmups.remove(player.getUniqueId());
                    BukkitTask t = warmupTasks.remove(player.getUniqueId());
                    if (t != null) t.cancel();
                    if (destination.getWorld() != null) {
                        player.teleport(destination);
                        player.sendActionBar(miniMessage.deserialize("<green>Teleported to <gold>" + label + "<green>!"));
                    }
                }
            }
        }, 0L, 20L);

        warmupTasks.put(player.getUniqueId(), task);
    }

    public void cancelWarmup(Player player, boolean notify) {
        Long removed = activeWarmups.remove(player.getUniqueId());
        BukkitTask task = warmupTasks.remove(player.getUniqueId());
        if (task != null) {
            task.cancel();
        }
        if (notify && removed != null && player.isOnline()) {
            player.sendActionBar(miniMessage.deserialize("<red>Teleport cancelled! You moved or took damage."));
        }
    }

    public void openDoubleChestEnderchest(Player viewer, Player target) {
        String titleText = target.getName() + "'s Enderchest";
        Inventory inv = Bukkit.createInventory(new EnderchestHolder(target.getUniqueId()), 54, Component.text(titleText));
        ItemStack[] contents = target.getEnderChest().getContents();
        for (int i = 0; i < Math.min(54, contents.length); i++) {
            ItemStack item = contents[i];
            if (item != null && !item.getType().isAir()) {
                inv.setItem(i, decorateItemWithWorthAndShulker(item.clone()));
            }
        }
        viewer.openInventory(inv);
    }

    public ItemStack decorateItemWithWorthAndShulker(ItemStack original) {
        if (original == null || original.getType().isAir()) return original;
        ItemMeta meta = original.getItemMeta();
        if (meta == null) return original;

        java.util.List<Component> lore = meta.lore() != null ? new Arrayjava.util.List<>(meta.lore()) : new Arrayjava.util.List<>();
        double totalWorth = calculateItemSellValue(original);
        if (totalWorth > 0.0) {
            lore.add(Component.empty());
            lore.add(Component.text("~ $ " + formatMoney(totalWorth), NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
        }

        if (meta instanceof BlockStateMeta bsm && bsm.getBlockState() instanceof ShulkerBox shulker) {
            int nonEmptyStacks = 0;
            for (ItemStack c : shulker.getInventory().getContents()) {
                if (c != null && !c.getType().isAir()) {
                    nonEmptyStacks++;
                }
            }
            if (nonEmptyStacks > 0) {
                lore.add(Component.text("Contains " + nonEmptyStacks + " stack(s)", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
                lore.add(Component.text("LEFT ALT+LEFT SHIFT: view full contents", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false));
            }
        }

        meta.lore(lore);
        original.setItemMeta(meta);
        return original;
    }

    public void openStatsDialog(Player viewer, Player target) {
        int kills = target.getStatistic(Statistic.PLAYER_KILLS);
        int deaths = target.getStatistic(Statistic.DEATHS);
        int shards = playersConfig.getInt("players." + target.getUniqueId() + ".shards", 0);
        double bal = getBalance(target);

        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(Component.text("Stats: " + target.getName()))
                        .body(List.of(
                                DialogBody.plainMessage(Component.text("Kills: " + kills + " | Deaths: " + deaths)),
                                DialogBody.plainMessage(Component.text("Money: $" + formatMoney(bal) + " | Shards: " + shards)),
                                DialogBody.plainMessage(Component.text("Keyall : " + formatKeyallTimer()))
                        ))
                        .build())
                .type(DialogType.notice(ActionButton.create(
                        Component.text("Close"),
                        Component.text("Close stats window"),
                        120,
                        DialogAction.customClick((view, audience) -> {}, null)
                )))
        );
        viewer.showDialog(dialog);
    }

    public void openProfileDialog(Player viewer, Player target) {
        String uuidStr = target.getUniqueId().toString();
        String bio = playersConfig.getString("players." + uuidStr + ".bio", "SMP Player");
        boolean afk = afkPlayers.contains(target.getUniqueId());

        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(Component.text("Profile: " + target.getName()))
                        .body(List.of(
                                DialogBody.plainMessage(Component.text("Status: " + (afk ? "AFK" : "Online"))),
                                DialogBody.plainMessage(Component.text("Bio: " + bio)),
                                DialogBody.plainMessage(Component.text("Server: " + getConfig().getString("server-name.plain", "EYAD SMP")))
                        ))
                        .build())
                .type(DialogType.notice(ActionButton.create(
                        Component.text("Close"),
                        Component.text("Close profile window"),
                        120,
                        DialogAction.customClick((view, audience) -> {}, null)
                )))
        );
        viewer.showDialog(dialog);
    }

    public void openKitsChestGui(Player player) {
        Inventory inv = Bukkit.createInventory(new KitsGuiHolder(), 27, Component.text("Kits"));
        int slot = 0;
        for (KitData kit : kits.values()) {
            if (slot >= 27) break;
            ItemStack icon = new ItemStack(kit.icon());
            ItemMeta meta = icon.getItemMeta();
            if (meta != null) {
                meta.displayName(Component.text(kit.name().toUpperCase(Locale.ROOT), NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
                java.util.List<Component> lore = new Arrayjava.util.List<>();
                lore.add(Component.text("Required Rank: " + kit.requiredRank(), NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
                long left = getKitRemainingCooldown(player, kit);
                if (left > 0) {
                    lore.add(Component.text("Cooldown: " + left + "s", NamedTextColor.RED).decoration(TextDecoration.ITALIC, false));
                } else {
                    lore.add(Component.text("Click to claim kit!", NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
                }
                meta.lore(lore);
                icon.setItemMeta(meta);
            }
            inv.setItem(slot++, icon);
        }
        player.openInventory(inv);
    }

    public long getKitRemainingCooldown(Player player, KitData kit) {
        Map<String, Long> map = kitCooldowns.get(player.getUniqueId());
        if (map == null) return 0L;
        long expiresAt = map.getOrDefault(kit.name().toLowerCase(Locale.ROOT), 0L);
        return Math.max(0L, (expiresAt - System.currentTimeMillis()) / 1000L);
    }

    public void claimKit(Player player, String kitName) {
        KitData kit = kits.get(kitName.toLowerCase(Locale.ROOT));
        if (kit == null) {
            player.sendMessage(miniMessage.deserialize("<red>Kit not found: <white>" + kitName));
            return;
        }
        long left = getKitRemainingCooldown(player, kit);
        if (left > 0) {
            player.sendMessage(miniMessage.deserialize("<red>Kit on cooldown! Remaining: <yellow>" + left + "s"));
            return;
        }
        for (ItemStack item : kit.items()) {
            player.getInventory().addItem(item.clone());
        }
        kitCooldowns.computeIfAbsent(player.getUniqueId(), k -> new ConcurrentHashMap<>())
                .put(kit.name().toLowerCase(Locale.ROOT), System.currentTimeMillis() + (kit.cooldownSeconds() * 1000L));
        player.sendMessage(miniMessage.deserialize("<green>Claimed kit <gold>" + kit.name() + "<green>!"));
    }

    public void openWorthListChestGui(Player player, int page) {
        List> entries = new Arrayjava.util.List<>(sellWorthMap.entrySet());
        entries.sort(java.util.Map.Entry.comparingByKey(Comparator.comparing(Enum::name)));

        int pageSize = 45;
        int totalPages = Math.max(1, (int) Math.ceil((double) entries.size() / pageSize));
        int validPage = Math.max(0, Math.min(page, totalPages - 1));

        Inventory inv = Bukkit.createInventory(
                new WorthListHolder(validPage),
                54,
                Component.text("Worth List (Page " + (validPage + 1) + "/" + totalPages + ")")
        );

        int start = validPage * pageSize;
        int end = Math.min(entries.size(), start + pageSize);
        for (int i = start; i < end; i++) {
            java.util.Map.Entry<Material, Double> entry = entries.get(i);
            ItemStack stack = new ItemStack(entry.getKey());
            ItemMeta meta = stack.getItemMeta();
            if (meta != null) {
                java.util.List<Component> lore = new Arrayjava.util.List<>();
                lore.add(Component.text("Sell Worth: $" + formatMoney(entry.getValue()), NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
                lore.add(Component.text("Item: " + entry.getKey().name(), NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false));
                meta.lore(lore);
                stack.setItemMeta(meta);
            }
            inv.setItem(i - start, stack);
        }

        if (validPage > 0) {
            ItemStack prev = new ItemStack(Material.ARROW);
            ItemMeta pMeta = prev.getItemMeta();
            if (pMeta != null) {
                pMeta.displayName(Component.text("Previous Page", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false));
                prev.setItemMeta(pMeta);
            }
            inv.setItem(45, prev);
        }

        if (validPage + 1 < totalPages) {
            ItemStack next = new ItemStack(Material.ARROW);
            ItemMeta nMeta = next.getItemMeta();
            if (nMeta != null) {
                nMeta.displayName(Component.text("Next Page", NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
                next.setItemMeta(nMeta);
            }
            inv.setItem(53, next);
        }

        player.openInventory(inv);
    }

    public void openSellChestGui(Player player) {
        Inventory inv = Bukkit.createInventory(new SellGuiHolder(), 27, Component.text("Sell Items (Worth Prices)"));
        player.openInventory(inv);
    }

    public void openShopChestGui(Player player) {
        Inventory inv = Bukkit.createInventory(new ShopGuiHolder(), 27, Component.text("Server Shop"));
        ItemStack diamondItem = new ItemStack(Material.DIAMOND);
        ItemMeta dMeta = diamondItem.getItemMeta();
        if (dMeta != null) {
            dMeta.displayName(Component.text("Buy 1x Diamond", NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false));
            dMeta.lore(List.of(Component.text("Price: $15000.00", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false)));
            diamondItem.setItemMeta(dMeta);
        }
        inv.setItem(11, diamondItem);

        ItemStack emeraldItem = new ItemStack(Material.EMERALD);
        ItemMeta eMeta = emeraldItem.getItemMeta();
        if (eMeta != null) {
            eMeta.displayName(Component.text("Buy 1x Emerald", NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
            eMeta.lore(List.of(Component.text("Price: $500.00", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false)));
            emeraldItem.setItemMeta(eMeta);
        }
        inv.setItem(15, emeraldItem);

        player.openInventory(inv);
    }

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        if (!event.hasChangedBlock()) return;
        Player p = event.getPlayer();
        if (frozenPlayers.contains(p.getUniqueId())) {
            event.setTo(event.getFrom());
            return;
        }
        cancelWarmup(p, true);
    }

    @EventHandler
    public void onPlayerDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            cancelWarmup(player, true);
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        String path = "players." + p.getUniqueId();
        playersConfig.set(path + ".name", p.getName());
        playersConfig.set(path + ".last-ip", p.getAddress() != null ? p.getAddress().getAddress().getHostAddress() : "unknown");
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        cancelWarmup(event.getPlayer(), false);
        afkPlayers.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onAsyncChat(AsyncPlayerChatEvent event) {
        Player sender = event.getPlayer();
        if (frozenPlayers.contains(sender.getUniqueId())) {
            event.setCancelled(true);
            sender.sendMessage(miniMessage.deserialize("<red>You cannot chat while frozen."));
            return;
        }
        if (getConfig().getBoolean("features.chat-hover", true)) {
            Component hoverInfo = Component.text("Player: " + sender.getName() + "\nMoney: $" + formatMoney(getBalance(sender)), NamedTextColor.AQUA);
            Component msgComp = Component.text("<" + sender.getName() + "> ", NamedTextColor.GRAY)
                    .hoverEvent(HoverEvent.showText(hoverInfo))
                    .append(Component.text(event.getMessage(), NamedTextColor.WHITE));
            Bukkit.getScheduler().runTask(this, () -> Bukkit.broadcast(msgComp));
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Inventory top = event.getView().getTopInventory();

        if (top.getHolder() instanceof EnderchestHolder) {
            event.setCancelled(true);
            ItemStack clicked = event.getCurrentItem();
            if (clicked != null && !clicked.getType().isAir()) {
                double w = calculateItemSellValue(clicked);
                player.sendActionBar(miniMessage.deserialize("<gray>Item: <white>" + clicked.getType().name() + " <gray>| Worth: <green>$" + formatMoney(w)));
            }
        } else if (top.getHolder() instanceof WorthListHolder holder) {
            event.setCancelled(true);
            if (event.getRawSlot() == 45 && holder.page() > 0) {
                openWorthListChestGui(player, holder.page() - 1);
            } else if (event.getRawSlot() == 53) {
                openWorthListChestGui(player, holder.page() + 1);
            }
        } else if (top.getHolder() instanceof KitsGuiHolder) {
            event.setCancelled(true);
            ItemStack clicked = event.getCurrentItem();
            if (clicked != null && !clicked.getType().isAir()) {
                for (KitData kit : kits.values()) {
                    if (kit.icon() == clicked.getType()) {
                        claimKit(player, kit.name());
                        player.closeInventory();
                        break;
                    }
                }
            }
        } else if (top.getHolder() instanceof ShopGuiHolder) {
            event.setCancelled(true);
            if (event.getRawSlot() == 11) {
                double price = 15000.0;
                if (getBalance(player) >= price) {
                    if (vaultEconomy != null) vaultEconomy.withdrawPlayer(player, price);
                    player.getInventory().addItem(new ItemStack(Material.DIAMOND, 1));
                    player.sendMessage(miniMessage.deserialize("<green>Bought 1x Diamond for <yellow>$15000.00<green>!"));
                } else {
                    player.sendMessage(miniMessage.deserialize("<red>Insufficient balance!"));
                }
            } else if (event.getRawSlot() == 15) {
                double price = 500.0;
                if (getBalance(player) >= price) {
                    if (vaultEconomy != null) vaultEconomy.withdrawPlayer(player, price);
                    player.getInventory().addItem(new ItemStack(Material.EMERALD, 1));
                    player.sendMessage(miniMessage.deserialize("<green>Bought 1x Emerald for <yellow>$500.00<green>!"));
                } else {
                    player.sendMessage(miniMessage.deserialize("<red>Insufficient balance!"));
                }
            }
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        if (event.getInventory().getHolder() instanceof SellGuiHolder) {
            double totalEarned = 0.0;
            for (ItemStack stack : event.getInventory().getContents()) {
                if (stack != null && !stack.getType().isAir()) {
                    double val = calculateItemSellValue(stack);
                    if (val > 0.0) {
                        totalEarned += val;
                    } else {
                        player.getInventory().addItem(stack);
                    }
                }
            }
            if (totalEarned > 0.0) {
                giveMoney(player, totalEarned);
                player.sendMessage(miniMessage.deserialize("<green>Sold items for <yellow>$" + formatMoney(totalEarned) + "<green>!"));
            }
        }
    }

    private void registerAllCommands() {
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, registrar -> {
            registerCommand(registrar.registrar(), "worth", (sender, args) -> {
                if (args.length == 0) {
                    if (sender instanceof Player p) {
                        ItemStack hand = p.getInventory().getItemInMainHand();
                        if (hand.getType().isAir()) {
                            p.sendMessage(miniMessage.deserialize("<red>Usage: /worth <item> <price> or hold an item."));
                            return;
                        }
                        double val = getSellWorth(hand.getType());
                        p.sendMessage(miniMessage.deserialize("<gray>" + hand.getType().name() + " sell worth: <green>$" + formatMoney(val)));
                    }
                    return;
                }
                Material mat = Material.matchMaterial(args[0].toUpperCase(Locale.ROOT));
                if (mat == null) {
                    sender.sendMessage(miniMessage.deserialize("<red>Unknown item: <white>" + args[0]));
                    return;
                }
                if (args.length == 1) {
                    sender.sendMessage(miniMessage.deserialize("<gray>" + mat.name() + " sell worth: <green>$" + formatMoney(getSellWorth(mat))));
                    return;
                }
                if (!sender.hasPermission("smpeyadcore.worth.set") && !sender.isOp()) {
                    sender.sendMessage(miniMessage.deserialize("<red>No permission to set worth prices."));
                    return;
                }
                double parsed = parsePriceShorthand(args[1]);
                if (parsed < 0) {
                    sender.sendMessage(miniMessage.deserialize("<red>Invalid price! Examples: <yellow>10.67 <red>or <yellow>10k"));
                    return;
                }
                setSellWorth(mat, parsed);
                sender.sendMessage(miniMessage.deserialize("<green>Set <aqua>" + mat.name() + " <green>sell worth to <yellow>$" + formatMoney(parsed)));
            });

            registerCommand(registrar.registrar(), "worthlist", (sender, args) -> {
                if (sender instanceof Player p) {
                    openWorthListChestGui(p, 0);
                }
            });

            registerCommand(registrar.registrar(), "sell", (sender, args) -> {
                if (sender instanceof Player p) {
                    openSellChestGui(p);
                }
            });

            registerCommand(registrar.registrar(), "shop", (sender, args) -> {
                if (sender instanceof Player p) {
                    openShopChestGui(p);
                }
            });

            registerCommand(registrar.registrar(), "kits", (sender, args) -> {
                if (sender instanceof Player p) {
                    openKitsChestGui(p);
                }
            });

            registerCommand(registrar.registrar(), "kit", (sender, args) -> {
                if (sender instanceof Player p) {
                    if (args.length == 0) {
                        openKitsChestGui(p);
                    } else {
                        claimKit(p, args[0]);
                    }
                }
            });

            registerCommand(registrar.registrar(), "stats", (sender, args) -> {
                if (sender instanceof Player p) {
                    Player target = args.length > 0 ? Bukkit.getPlayer(args[0]) : p;
                    if (target == null) {
                        p.sendMessage(miniMessage.deserialize("<red>Player not found."));
                        return;
                    }
                    openStatsDialog(p, target);
                }
            });

            registerCommand(registrar.registrar(), "profile", (sender, args) -> {
                if (sender instanceof Player p) {
                    Player target = args.length > 0 ? Bukkit.getPlayer(args[0]) : p;
                    if (target == null) {
                        p.sendMessage(miniMessage.deserialize("<red>Player not found."));
                        return;
                    }
                    openProfileDialog(p, target);
                }
            });

            registerCommand(registrar.registrar(), "bal", (sender, args) -> {
                if (sender instanceof Player p) {
                    p.sendMessage(miniMessage.deserialize("<gray>Balance: <green>$" + formatMoney(getBalance(p))));
                }
            });

            registerCommand(registrar.registrar(), "pay", (sender, args) -> {
                if (!(sender instanceof Player p)) return;
                if (args.length < 2) {
                    p.sendMessage(miniMessage.deserialize("<red>Usage: /pay <player> <amount>"));
                    return;
                }
                Player target = Bukkit.getPlayer(args[0]);
                double amt = parsePriceShorthand(args[1]);
                if (target == null || amt <= 0 || getBalance(p) < amt) {
                    p.sendMessage(miniMessage.deserialize("<red>Invalid target or amount."));
                    return;
                }
                if (vaultEconomy != null) vaultEconomy.withdrawPlayer(p, amt);
                giveMoney(target, amt);
                p.sendMessage(miniMessage.deserialize("<green>Sent <yellow>$" + formatMoney(amt) + " <green>to <aqua>" + target.getName()));
                target.sendMessage(miniMessage.deserialize("<green>Received <yellow>$" + formatMoney(amt) + " <green>from <aqua>" + p.getName()));
            });

            registerCommand(registrar.registrar(), "spawn", (sender, args) -> {
                if (sender instanceof Player p) {
                    World w = Bukkit.getWorlds().get(0);
                    Location loc = w.getSpawnLocation();
                    startTeleportWithWarmup(p, loc, "Spawn");
                }
            });

            registerCommand(registrar.registrar(), "setspawn", (sender, args) -> {
                if (sender instanceof Player p && (p.isOp() || p.hasPermission("smpeyadcore.setspawn"))) {
                    p.getWorld().setSpawnLocation(p.getLocation());
                    p.sendMessage(miniMessage.deserialize("<green>Spawn location updated!"));
                }
            });

            registerCommand(registrar.registrar(), "rtp", (sender, args) -> {
                if (!(sender instanceof Player p)) return;
                long cd = getConfig().getInt("teleport.rtp-cooldown-seconds", 30) * 1000L;
                long now = System.currentTimeMillis();
                long last = rtpCooldowns.getOrDefault(p.getUniqueId(), 0L);
                if (now - last < cd) {
                    long left = (cd - (now - last)) / 1000L;
                    p.sendMessage(miniMessage.deserialize("<red>RTP cooldown: <yellow>" + left + "s"));
                    return;
                }
                rtpCooldowns.put(p.getUniqueId(), now);
                int minR = getConfig().getInt("teleport.rtp-min-radius", 100);
                int maxR = getConfig().getInt("teleport.rtp-max-radius", 5000);
                int dist = ThreadLocalRandom.current().nextInt(minR, Math.max(minR + 1, maxR));
                double angle = ThreadLocalRandom.current().nextDouble(0, Math.PI * 2);
                int x = p.getLocation().getBlockX() + (int) (Math.cos(angle) * dist);
                int z = p.getLocation().getBlockZ() + (int) (Math.sin(angle) * dist);
                World world = p.getWorld();
                int y = world.getHighestBlockYAt(x, z) + 1;
                Location target = new Location(world, x + 0.5, y, z + 0.5);
                startTeleportWithWarmup(p, target, "Random Location");
            });

            registerCommand(registrar.registrar(), "tpa", (sender, args) -> {
                if (!(sender instanceof Player p)) return;
                if (args.length < 1) {
                    p.sendMessage(miniMessage.deserialize("<red>Usage: /tpa <player>"));
                    return;
                }
                Player target = Bukkit.getPlayer(args[0]);
                if (target == null || target.equals(p)) {
                    p.sendMessage(miniMessage.deserialize("<red>Player not found."));
                    return;
                }
                tpaRequests.put(target.getUniqueId(), new PendingTpa(p.getUniqueId(), false, System.currentTimeMillis() + 60_000L));
                p.sendMessage(miniMessage.deserialize("<green>TPA request sent to <aqua>" + target.getName()));
                target.sendMessage(miniMessage.deserialize("<aqua>" + p.getName() + " <yellow>wants to teleport to you. Type <green>/tpaccept <yellow>or <red>/tpdeny"));
            });

            registerCommand(registrar.registrar(), "tpahere", (sender, args) -> {
                if (!(sender instanceof Player p)) return;
                if (args.length < 1) {
                    p.sendMessage(miniMessage.deserialize("<red>Usage: /tpahere <player>"));
                    return;
                }
                Player target = Bukkit.getPlayer(args[0]);
                if (target == null || target.equals(p)) {
                    p.sendMessage(miniMessage.deserialize("<red>Player not found."));
                    return;
                }
                tpaRequests.put(target.getUniqueId(), new PendingTpa(p.getUniqueId(), true, System.currentTimeMillis() + 60_000L));
                p.sendMessage(miniMessage.deserialize("<green>TPAHERE request sent to <aqua>" + target.getName()));
                target.sendMessage(miniMessage.deserialize("<aqua>" + p.getName() + " <yellow>wants you to teleport to them. Type <green>/tpaccept <yellow>or <red>/tpdeny"));
            });

            registerCommand(registrar.registrar(), "tpaccept", (sender, args) -> {
                if (!(sender instanceof Player p)) return;
                PendingTpa req = tpaRequests.remove(p.getUniqueId());
                if (req == null || System.currentTimeMillis() > req.expiresAt()) {
                    p.sendMessage(miniMessage.deserialize("<red>No pending TPA request."));
                    return;
                }
                Player requester = Bukkit.getPlayer(req.requesterId());
                if (requester == null) {
                    p.sendMessage(miniMessage.deserialize("<red>Requester is offline."));
                    return;
                }
                if (req.here()) {
                    startTeleportWithWarmup(p, requester.getLocation(), requester.getName());
                } else {
                    startTeleportWithWarmup(requester, p.getLocation(), p.getName());
                }
                p.sendMessage(miniMessage.deserialize("<green>Teleport request accepted."));
            });

            registerCommand(registrar.registrar(), "tpdeny", (sender, args) -> {
                if (!(sender instanceof Player p)) return;
                PendingTpa removed = tpaRequests.remove(p.getUniqueId());
                if (removed != null) {
                    p.sendMessage(miniMessage.deserialize("<yellow>Teleport request denied."));
                } else {
                    p.sendMessage(miniMessage.deserialize("<red>No pending TPA request."));
                }
            });

            registerCommand(registrar.registrar(), "afk", (sender, args) -> {
                if (!(sender instanceof Player p)) return;
                if (afkPlayers.contains(p.getUniqueId())) {
                    afkPlayers.remove(p.getUniqueId());
                    afkRewardTimers.remove(p.getUniqueId());
                    p.sendMessage(miniMessage.deserialize("<yellow>You are no longer AFK."));
                } else {
                    afkPlayers.add(p.getUniqueId());
                    int interval = Math.max(10, getConfig().getInt("afk.reward-interval-seconds", 60));
                    afkRewardTimers.put(p.getUniqueId(), System.currentTimeMillis() + interval * 1000L);
                    p.sendMessage(miniMessage.deserialize("<green>You are now AFK. Earning shards every <yellow>" + interval + "s<green>!"));
                }
            });

            registerCommand(registrar.registrar(), "keyall", (sender, args) -> {
                if (args.length > 0 && args[0].equalsIgnoreCase("drop") && (sender.isOp() || sender.hasPermission("smpeyadcore.keyall.admin"))) {
                    executeKeyAllDrop();
                    sender.sendMessage(miniMessage.deserialize("<green>Dropped KeyAll keys now!"));
                    return;
                }
                sender.sendMessage(miniMessage.deserialize("<gold>Keyall : <yellow>" + formatKeyallTimer()));
            });

            registerCommand(registrar.registrar(), "eyadcore", (sender, args) -> {
                if (args.length > 0 && args[0].equalsIgnoreCase("reload") && (sender.isOp() || sender.hasPermission("smpeyadcore.admin"))) {
                    reloadConfig();
                    loadWorthPrices();
                    sender.sendMessage(miniMessage.deserialize("<green>smpeyadcore configuration and worth prices reloaded!"));
                    return;
                }
                sender.sendMessage(miniMessage.deserialize("<gradient:#a855f7:#38bdf8><bold>smpeyadcore</bold></gradient> <gray>v1.0.0-SNAPSHOT | Keyall : <yellow>" + formatKeyallTimer()));
            });

            registerCommand(registrar.registrar(), "help", (sender, args) -> {
                sender.sendMessage(miniMessage.deserialize("<gold><bold>smpeyadcore Commands:</bold> <gray>/worth, /worthlist, /sell, /shop, /kits, /stats, /profile, /bal, /pay, /spawn, /rtp, /tpa, /tpahere, /tpaccept, /tpdeny, /afk, /keyall, /eyadcore"));
            });
        });
    }

    private void registerCommand(io.papermc.paper.command.brigadier.Commands registrar, String name, CommandExecutorSimple executor) {
        registrar.register(name, new BasicCommand() {
            @Override
            public void execute(CommandSourceStack sourceStack, String[] args) {
                executor.run(sourceStack.getSender(), args);
            }
        });
    }

    @FunctionalInterface
    private interface CommandExecutorSimple {
        void run(CommandSender sender, String[] args);
    }

    private record KitData(String name, String requiredRank, Material icon, long cooldownSeconds, java.util.List<ItemStack> items) {}
    private record PendingTpa(UUID requesterId, boolean here, long expiresAt) {}

    public static class EnderchestHolder implements InventoryHolder {
        private final UUID targetUuid;
        public EnderchestHolder(UUID targetUuid) { this.targetUuid = targetUuid; }
        public UUID targetUuid() { return targetUuid; }
        @Override public Inventory getInventory() { return null; }
    }

    public static class WorthListHolder implements InventoryHolder {
        private final int page;
        public WorthListHolder(int page) { this.page = page; }
        public int page() { return page; }
        @Override public Inventory getInventory() { return null; }
    }

    public static class KitsGuiHolder implements InventoryHolder {
        @Override public Inventory getInventory() { return null; }
    }

    public static class SellGuiHolder implements InventoryHolder {
        @Override public Inventory getInventory() { return null; }
    }

    public static class ShopGuiHolder implements InventoryHolder {
        @Override public Inventory getInventory() { return null; }
    }
}
