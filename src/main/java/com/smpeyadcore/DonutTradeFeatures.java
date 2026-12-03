package com.smpeyadcore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;

public class DonutTradeFeatures implements Listener, CommandExecutor {

    private final SmpEyadCorePlugin plugin;
    private final NamespacedKey spawnerTypeKey;
    private final NamespacedKey spawnerCountKey;

    private final Map<String, SpawnerStorage> spawnerStorages = new HashMap<>();
    private final Map<UUID, UUID> pendingRequests = new HashMap<>();
    private final Map<UUID, TradeSession> activeSessions = new HashMap<>();

    private BukkitTask spawnerTask;

    public DonutTradeFeatures(SmpEyadCorePlugin plugin) {
        this.plugin = plugin;
        this.spawnerTypeKey = new NamespacedKey(plugin, "donut_spawner_type");
        this.spawnerCountKey = new NamespacedKey(plugin, "donut_spawner_count");
        startSpawnerProductionTask();
    }

    public void shutdown() {
        if (spawnerTask != null) {
            spawnerTask.cancel();
        }
    }

    private void startSpawnerProductionTask() {
        spawnerTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Map.Entry<String, SpawnerStorage> entry : new ArrayList<>(spawnerStorages.entrySet())) {
                SpawnerStorage storage = entry.getValue();
                if (storage == null || storage.location.getWorld() == null) {
                    continue;
                }
                if (!storage.location.getWorld().isChunkLoaded(storage.location.getBlockX() >> 4, storage.location.getBlockZ() >> 4)) {
                    continue;
                }
                Block block = storage.location.getBlock();
                if (block.getType() != Material.SPAWNER) {
                    continue;
                }
                Material dropMat = getDropMaterialForEntity(storage.entityType);
                int amountToAdd = Math.max(1, storage.stackSize);
                storage.storedDrops.merge(dropMat, amountToAdd, Integer::sum);
            }
        }, 200L, 200L);
    }

    private Material getDropMaterialForEntity(EntityType type) {
        return switch (type) {
            case ZOMBIE, ZOMBIE_VILLAGER, HUSK, DROWNED -> Material.ROTTEN_FLESH;
            case SKELETON, STRAY, WITHER_SKELETON -> Material.BONE;
            case SPIDER, CAVE_SPIDER -> Material.STRING;
            case CREEPER -> Material.GUNPOWDER;
            case ENDERMAN -> Material.ENDER_PEARL;
            case BLAZE -> Material.BLAZE_ROD;
            case SLIME -> Material.SLIME_BALL;
            case COW, MOOSHROOM -> Material.BEEF;
            case SHEEP -> Material.MUTTON;
            case CHICKEN -> Material.CHICKEN;
            case IRON_GOLEM -> Material.IRON_INGOT;
            case PIGLIN, ZOMBIFIED_PIGLIN -> Material.GOLD_INGOT;
            default -> Material.PORKCHOP;
        };
    }

    private double getItemUnitPrice(Material material) {
        return switch (material) {
            case ROTTEN_FLESH, BONE, STRING -> 2.5;
            case GUNPOWDER, SLIME_BALL -> 5.0;
            case BEEF, MUTTON, CHICKEN, PORKCHOP -> 4.0;
            case IRON_INGOT -> 8.0;
            case GOLD_INGOT, BLAZE_ROD -> 10.0;
            case ENDER_PEARL -> 12.0;
            default -> 3.0;
        };
    }

    private String locationKey(Location loc) {
        return loc.getWorld().getName() + ":" + loc.getBlockX() + ":" + loc.getBlockY() + ":" + loc.getBlockZ();
    }

    public ItemStack createDonutSpawnerItem(EntityType type, int stackSize) {
        int validStack = Math.max(1, stackSize);
        ItemStack item = new ItemStack(Material.SPAWNER, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            String cleanName = formatEnumName(type.name());
            meta.displayName(
                    Component.text(cleanName + " Spawner", NamedTextColor.GOLD)
                            .decoration(TextDecoration.ITALIC, false)
            );
            List<Component> lore = new ArrayList<>();
            lore.add(
                    Component.text("Type: " + cleanName, NamedTextColor.YELLOW)
                            .decoration(TextDecoration.ITALIC, false)
            );
            lore.add(
                    Component.text("Stack Count: " + validStack, NamedTextColor.AQUA)
                            .decoration(TextDecoration.ITALIC, false)
            );
            lore.add(
                    Component.text("Mine with Silk Touch | Right-Click to Collect/Sell", NamedTextColor.GRAY)
                            .decoration(TextDecoration.ITALIC, false)
            );
            meta.lore(lore);
            meta.getPersistentDataContainer().set(spawnerTypeKey, PersistentDataType.STRING, type.name());
            meta.getPersistentDataContainer().set(spawnerCountKey, PersistentDataType.INTEGER, validStack);
            item.setItemMeta(meta);
        }
        return item;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSpawnerBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (block.getType() != Material.SPAWNER) {
            return;
        }
        Player player = event.getPlayer();
        ItemStack tool = player.getInventory().getItemInMainHand();
        boolean hasSilkTouch = tool.getEnchantmentLevel(Enchantment.SILK_TOUCH) > 0;

        if (!hasSilkTouch) {
            event.setCancelled(true);
            player.sendActionBar(
                    Component.text("You need Silk Touch to break a spawner!", NamedTextColor.RED)
            );
            return;
        }

        String key = locationKey(block.getLocation());
        SpawnerStorage storage = spawnerStorages.remove(key);

        EntityType type = EntityType.PIG;
        int count = 1;

        if (storage != null) {
            type = storage.entityType;
            count = storage.stackSize;
            giveOrDropMap(player, storage.storedDrops);
        } else if (block.getState() instanceof CreatureSpawner spawner && spawner.getSpawnedType() != null) {
            type = spawner.getSpawnedType();
        }

        event.setExpToDrop(0);
        event.setDropItems(false);
        ItemStack drop = createDonutSpawnerItem(type, count);
        block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), drop);
        player.sendActionBar(
                Component.text("Picked up " + count + "x " + formatEnumName(type.name()) + " Spawner", NamedTextColor.GOLD)
        );
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSpawnerPlace(BlockPlaceEvent event) {
        ItemStack item = event.getItemInHand();
        if (item.getType() != Material.SPAWNER) {
            return;
        }

        EntityType type = EntityType.PIG;
        int addedCount = 1;

        if (item.hasItemMeta()) {
            ItemMeta meta = item.getItemMeta();
            String rawType = meta.getPersistentDataContainer().get(spawnerTypeKey, PersistentDataType.STRING);
            Integer storedCount = meta.getPersistentDataContainer().get(spawnerCountKey, PersistentDataType.INTEGER);
            if (rawType != null) {
                try {
                    type = EntityType.valueOf(rawType);
                } catch (IllegalArgumentException ignored) {
                    type = EntityType.PIG;
                }
            }
            if (storedCount != null && storedCount > 0) {
                addedCount = storedCount;
            }
        }

        Block block = event.getBlockPlaced();
        if (block.getState() instanceof CreatureSpawner spawner) {
            spawner.setSpawnedType(type);
            spawner.update(true);
        }

        String key = locationKey(block.getLocation());
final var final_key = key;
final var final_block = block;
            SpawnerStorage storage = spawnerStorages.get(key);
final var final_storage = storage;
final var final_type = type;
        SpawnerStorage final_storage = spawnerStorages.computeIfAbsent(final_key, k -> new SpawnerStorage(final_block.getLocation(), final_type, 0));
            SpawnerStorage storage = spawnerStorages.get(key);
        storage.entityType = type;
        storage.stackSize += addedCount;
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawnerRightClick(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null || block.getType() != Material.SPAWNER) {
            return;
        }
        Player player = event.getPlayer();
        if (player.isSneaking()) {
            return;
        }

        event.setCancelled(true);
        String key = locationKey(block.getLocation());
        SpawnerStorage storage = spawnerStorages.computeIfAbsent(key, k -> {
            EntityType detected = EntityType.PIG;
            if (block.getState() instanceof CreatureSpawner cs && cs.getSpawnedType() != null) {
                detected = cs.getSpawnedType();
            }
            return new SpawnerStorage(block.getLocation(), detected, 1);
        });

        openSpawnerGui(player, key, storage);
    }

    private void openSpawnerGui(Player player, String key, SpawnerStorage storage) {
        SpawnerMenuHolder holder = new SpawnerMenuHolder(key);
        Inventory inv = Bukkit.createInventory(
                holder,
                27,
                Component.text(formatEnumName(storage.entityType.name()) + " Spawner (x" + storage.stackSize + ")")
        );
        holder.setInventory(inv);

        int totalItems = storage.storedDrops.values().stream().mapToInt(Integer::intValue).sum();
        double totalMoney = 0.0;
        for (Map.Entry<Material, Integer> e : storage.storedDrops.entrySet()) {
            totalMoney += e.getValue() * getItemUnitPrice(e.getKey());
        }

        ItemStack collectBtn = new ItemStack(Material.HOPPER, 1);
        ItemMeta collectMeta = collectBtn.getItemMeta();
        if (collectMeta != null) {
            collectMeta.displayName(Component.text("Collect Drops", NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
            collectMeta.lore(List.of(
                    Component.text("Stored Items: " + totalItems, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                    Component.text("Click to move items to your inventory", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false)
            ));
            collectBtn.setItemMeta(collectMeta);
        }

        ItemStack sellBtn = new ItemStack(Material.GOLD_INGOT, 1);
        ItemMeta sellMeta = sellBtn.getItemMeta();
        if (sellMeta != null) {
            sellMeta.displayName(Component.text("Sell All Drops", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
            sellMeta.lore(List.of(
                    Component.text("Estimated Value: $" + String.format(Locale.US, "%.2f", totalMoney), NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false),
                    Component.text("Click to sell stored drops for money", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false)
            ));
            sellBtn.setItemMeta(sellMeta);
        }

        ItemStack infoBtn = new ItemStack(Material.SPAWNER, Math.max(1, Math.min(64, storage.stackSize)));
        ItemMeta infoMeta = infoBtn.getItemMeta();
        if (infoMeta != null) {
            infoMeta.displayName(Component.text("Spawner Stack: x" + storage.stackSize, NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false));
            infoBtn.setItemMeta(infoMeta);
        }

        inv.setItem(11, collectBtn);
        inv.setItem(13, infoBtn);
        inv.setItem(15, sellBtn);

        player.openInventory(inv);
    }

    @EventHandler
    public void onSpawnerMenuClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof SpawnerMenuHolder holder)) {
            return;
        }
        event.setCancelled(true);
        if (event.getClickedInventory() == null || !event.getClickedInventory().equals(top)) {
            return;
        }

        SpawnerStorage storage = spawnerStorages.get(holder.locationKey);
        if (storage == null) {
            player.closeInventory();
            return;
        }
        int slot = event.getRawSlot();
        if (slot == 11) {
            giveOrDropMap(player, storage.storedDrops);
            storage.storedDrops.clear();
            player.sendMessage(Component.text("Collected all spawner drops.", NamedTextColor.GREEN));
            openSpawnerGui(player, holder.locationKey, storage);
        } else if (slot == 15) {
            double payout = 0.0;
            for (Map.Entry<Material, Integer> e : storage.storedDrops.entrySet()) {
                payout += e.getValue() * getItemUnitPrice(e.getKey());
            }
            storage.storedDrops.clear();
            if (payout > 0.0) {
                givePlayerMoney(player, payout);
                player.sendMessage(Component.text("Sold spawner drops for $" + String.format(Locale.US, "%.2f", payout), NamedTextColor.GOLD));
            } else {
                player.sendMessage(Component.text("No stored drops to sell.", NamedTextColor.RED));
            }
            openSpawnerGui(player, holder.locationKey, storage);
        }
    }

    private void givePlayerMoney(Player player, double amount) {
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "eco give " + player.getName() + " " + String.format(Locale.US, "%.2f", amount));
    }

    private void giveOrDropMap(Player player, Map<Material, Integer> drops) {
        for (Map.Entry<Material, Integer> entry : drops.entrySet()) {
            int remaining = entry.getValue();
            int maxStack = Math.max(1, entry.getKey().getMaxStackSize());
            while (remaining > 0) {
                int batch = Math.min(remaining, maxStack);
                ItemStack stack = new ItemStack(entry.getKey(), batch);
                ShopDropGuard.giveItemAtFeetIfFull(player, stack);
                remaining -= batch;
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onShiftRightClickPlayer(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (!(event.getRightClicked() instanceof Player target)) {
            return;
        }
        Player sender = event.getPlayer();
        if (!sender.isSneaking()) {
            return;
        }
        event.setCancelled(true);
        handleTradeRequest(sender, target);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Players only.", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0) {
            player.sendMessage(Component.text("Usage: /trade <player|accept|deny>", NamedTextColor.YELLOW));
            return true;
        }

        if (args[0].equalsIgnoreCase("accept")) {
            UUID requesterId = pendingRequests.remove(player.getUniqueId());
            if (requesterId == null) {
                player.sendMessage(Component.text("You have no pending trade request.", NamedTextColor.RED));
                return true;
            }
            Player requester = Bukkit.getPlayer(requesterId);
            if (requester == null || !requester.isOnline()) {
                player.sendMessage(Component.text("That player is no longer online.", NamedTextColor.RED));
                return true;
            }
            openTradeGui(requester, player);
            return true;
        }

        if (args[0].equalsIgnoreCase("deny")) {
            UUID requesterId = pendingRequests.remove(player.getUniqueId());
            if (requesterId != null) {
                Player requester = Bukkit.getPlayer(requesterId);
                if (requester != null && requester.isOnline()) {
                    requester.sendMessage(Component.text(player.getName() + " declined your trade.", NamedTextColor.RED));
                }
            }
            player.sendMessage(Component.text("Trade request declined.", NamedTextColor.GRAY));
            return true;
        }

        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            target = Bukkit.getPlayer(args[0]);
        }
        if (target == null || !target.isOnline()) {
            player.sendMessage(Component.text("Player not found or offline.", NamedTextColor.RED));
            return true;
        }
        if (target.getUniqueId().equals(player.getUniqueId())) {
            player.sendMessage(Component.text("You cannot trade with yourself.", NamedTextColor.RED));
            return true;
        }

        handleTradeRequest(player, target);
        return true;
    }

    private void handleTradeRequest(Player sender, Player target) {
        UUID existingRequester = pendingRequests.get(sender.getUniqueId());
        if (existingRequester != null && existingRequester.equals(target.getUniqueId())) {
            pendingRequests.remove(sender.getUniqueId());
            openTradeGui(target, sender);
            return;
        }

        pendingRequests.put(target.getUniqueId(), sender.getUniqueId());
        sender.sendMessage(Component.text("Trade request sent to " + target.getName() + ".", NamedTextColor.GREEN));
        target.sendMessage(
                Component.text(sender.getName() + " wants to trade! Type ", NamedTextColor.GOLD)
                        .append(Component.text("/trade accept", NamedTextColor.GREEN))
                        .append(Component.text(" or ", NamedTextColor.GOLD))
                        .append(Component.text("/trade deny", NamedTextColor.RED))
        );
    }

    private void openTradeGui(Player player1, Player player2) {
        TradeMenuHolder holder = new TradeMenuHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, Component.text("Trade: " + player1.getName() + " <-> " + player2.getName()));
        holder.setInventory(inv);
        TradeSession session = new TradeSession(player1.getUniqueId(), player2.getUniqueId(), inv);

        for (int row = 0; row < 6; row++) {
            inv.setItem(row * 9 + 4, createGlass(Material.GRAY_STAINED_GLASS_PANE, " "));
        }
        inv.setItem(46, createGlass(Material.RED_STAINED_GLASS_PANE, "Click to Ready (" + player1.getName() + ")"));
        inv.setItem(52, createGlass(Material.RED_STAINED_GLASS_PANE, "Click to Ready (" + player2.getName() + ")"));

        activeSessions.put(player1.getUniqueId(), session);
        activeSessions.put(player2.getUniqueId(), session);

        player1.openInventory(inv);
        player2.openInventory(inv);
    }

    private ItemStack createGlass(Material material, String name) {
        ItemStack pane = new ItemStack(material, 1);
        ItemMeta meta = pane.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text(name, NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false));
            pane.setItemMeta(meta);
        }
        return pane;
    }

    @EventHandler
    public void onTradeClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof TradeMenuHolder)) {
            return;
        }
        TradeSession session = activeSessions.get(player.getUniqueId());
        if (session == null || !top.equals(session.inventory)) {
            return;
        }

        int rawSlot = event.getRawSlot();
        if (rawSlot < 0 || rawSlot >= 54) {
            return;
        }

        int col = rawSlot % 9;
        if (col == 4 || rawSlot == 46 || rawSlot == 52) {
            event.setCancelled(true);
            if (rawSlot == 46 && player.getUniqueId().equals(session.player1)) {
                session.ready1 = !session.ready1;
                session.inventory.setItem(46, createGlass(
                        session.ready1 ? Material.LIME_STAINED_GLASS_PANE : Material.RED_STAINED_GLASS_PANE,
                        (session.ready1 ? "READY: " : "Not Ready: ") + Bukkit.getOfflinePlayer(session.player1).getName()
                ));
            } else if (rawSlot == 52 && player.getUniqueId().equals(session.player2)) {
                session.ready2 = !session.ready2;
                session.inventory.setItem(52, createGlass(
                        session.ready2 ? Material.LIME_STAINED_GLASS_PANE : Material.RED_STAINED_GLASS_PANE,
                        (session.ready2 ? "READY: " : "Not Ready: ") + Bukkit.getOfflinePlayer(session.player2).getName()
                ));
            }
            checkCompleteTrade(session);
            return;
        }

        boolean isLeftSide = col < 4;
        if (player.getUniqueId().equals(session.player1) && !isLeftSide) {
            event.setCancelled(true);
            return;
        }
        if (player.getUniqueId().equals(session.player2) && isLeftSide) {
            event.setCancelled(true);
            return;
        }

        session.ready1 = false;
        session.ready2 = false;
        session.inventory.setItem(46, createGlass(Material.RED_STAINED_GLASS_PANE, "Click to Ready"));
        session.inventory.setItem(52, createGlass(Material.RED_STAINED_GLASS_PANE, "Click to Ready"));
    }

    private void checkCompleteTrade(TradeSession session) {
        if (!session.ready1 || !session.ready2) {
            return;
        }
        session.completed = true;

        Player p1 = Bukkit.getPlayer(session.player1);
        Player p2 = Bukkit.getPlayer(session.player2);

        List<ItemStack> p1Items = new ArrayList<>();
        List<ItemStack> p2Items = new ArrayList<>();

        for (int row = 0; row < 6; row++) {
            for (int col = 0; col < 4; col++) {
                ItemStack item = session.inventory.getItem(row * 9 + col);
                if (item != null && item.getType() != Material.AIR) {
                    p1Items.add(item.clone());
                    session.inventory.setItem(row * 9 + col, null);
                }
            }
            for (int col = 5; col < 9; col++) {
                ItemStack item = session.inventory.getItem(row * 9 + col);
                if (item != null && item.getType() != Material.AIR) {
                    p2Items.add(item.clone());
                    session.inventory.setItem(row * 9 + col, null);
                }
            }
        }

        if (p1 != null && p1.isOnline()) {
            giveOrDropList(p1, p2Items);
            p1.sendMessage(Component.text("Trade completed!", NamedTextColor.GREEN));
            p1.closeInventory();
        }
        if (p2 != null && p2.isOnline()) {
            giveOrDropList(p2, p1Items);
            p2.sendMessage(Component.text("Trade completed!", NamedTextColor.GREEN));
            p2.closeInventory();
        }

        activeSessions.remove(session.player1);
        activeSessions.remove(session.player2);
    }

    @EventHandler
    public void onTradeClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        TradeSession session = activeSessions.get(player.getUniqueId());
        if (session == null || !event.getInventory().equals(session.inventory) || session.completed) {
            return;
        }

        session.completed = true;
        Player p1 = Bukkit.getPlayer(session.player1);
        Player p2 = Bukkit.getPlayer(session.player2);

        List<ItemStack> p1Items = new ArrayList<>();
        List<ItemStack> p2Items = new ArrayList<>();

        for (int row = 0; row < 6; row++) {
            for (int col = 0; col < 4; col++) {
                ItemStack item = session.inventory.getItem(row * 9 + col);
                if (item != null && item.getType() != Material.AIR) {
                    p1Items.add(item.clone());
                    session.inventory.setItem(row * 9 + col, null);
                }
            }
            for (int col = 5; col < 9; col++) {
                ItemStack item = session.inventory.getItem(row * 9 + col);
                if (item != null && item.getType() != Material.AIR) {
                    p2Items.add(item.clone());
                    session.inventory.setItem(row * 9 + col, null);
                }
            }
        }

        if (p1 != null && p1.isOnline()) {
            giveOrDropList(p1, p1Items);
            p1.sendMessage(Component.text("Trade cancelled.", NamedTextColor.RED));
            if (p1.getOpenInventory().getTopInventory().equals(session.inventory)) {
                p1.closeInventory();
            }
        }
        if (p2 != null && p2.isOnline()) {
            giveOrDropList(p2, p2Items);
            p2.sendMessage(Component.text("Trade cancelled.", NamedTextColor.RED));
            if (p2.getOpenInventory().getTopInventory().equals(session.inventory)) {
                p2.closeInventory();
            }
        }

        activeSessions.remove(session.player1);
        activeSessions.remove(session.player2);
    }

    private void giveOrDropList(Player player, List<ItemStack> items) {
        for (ItemStack item : items) {
            ShopDropGuard.giveItemAtFeetIfFull(player, item);
        }
    }

    private String formatEnumName(String raw) {
        String[] parts = raw.toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (!part.isEmpty()) {
                sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1)).append(" ");
            }
        }
        return sb.toString().trim();
    }

    private static final class SpawnerMenuHolder implements InventoryHolder {
        private final String locationKey;
        private Inventory inventory;

        private SpawnerMenuHolder(String locationKey) {
            this.locationKey = locationKey;
        }

        private void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final class TradeMenuHolder implements InventoryHolder {
        private Inventory inventory;

        private void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final class SpawnerStorage {
        private final Location location;
        private EntityType entityType;
        private int stackSize;
        private final Map<Material, Integer> storedDrops = new EnumMap<>(Material.class);

        private SpawnerStorage(Location location, EntityType entityType, int stackSize) {
            this.location = location;
            this.entityType = entityType;
            this.stackSize = stackSize;
        }
    }

    private static final class TradeSession {
        private final UUID player1;
        private final UUID player2;
        private final Inventory inventory;
        private boolean ready1;
        private boolean ready2;
        private boolean completed;

        private TradeSession(UUID player1, UUID player2, Inventory inventory) {
            this.player1 = player1;
            this.player2 = player2;
            this.inventory = inventory;
        }
    }
}
