package com.smpeyadcore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Locale;
import java.util.Map;

public class ShopDropGuard implements Listener, CommandExecutor {

    private final Plugin plugin;

    public ShopDropGuard(Plugin plugin) {
        this.plugin = plugin;
    }

    public static void giveItemAtFeetIfFull(Player player, ItemStack item) {
        if (player == null || item == null || item.getType() == Material.AIR || item.getAmount() <= 0) {
            return;
        }
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(item.clone());
        if (!leftover.isEmpty()) {
            Location feet = player.getLocation();
            for (ItemStack drop : leftover.values()) {
                if (drop != null && drop.getType() != Material.AIR && drop.getAmount() > 0) {
                    player.getWorld().dropItemNaturally(feet, drop);
                }
            }
            player.sendActionBar(
                    Component.text("Inventory full! Item dropped at your feet.", NamedTextColor.YELLOW)
            );
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Players only.", NamedTextColor.RED));
            return true;
        }
        openMainShopGui(player);
        return true;
    }

    public void openMainShopGui(Player player) {
        ShopMenuHolder holder = new ShopMenuHolder("MAIN");
        Inventory inv = Bukkit.createInventory(holder, 27, Component.text("Shop", NamedTextColor.GOLD));
        holder.setInventory(inv);

        inv.setItem(10, createCategoryButton(Material.DIAMOND_PICKAXE, "Tools & Gear", "Click to open Tools category"));
        inv.setItem(11, createCategoryButton(Material.END_STONE, "Blocks", "Click to open Blocks category"));
        inv.setItem(12, createCategoryButton(Material.NETHERRACK, "Nether & Raid", "Click to open Nether blocks"));
        inv.setItem(13, createCategoryButton(Material.TOTEM_OF_UNDYING, "Combat & Totems", "Click to open Combat items"));
        inv.setItem(14, createCategoryButton(Material.COOKED_BEEF, "Food", "Click to open Food items"));
        inv.setItem(15, createCategoryButton(Material.REDSTONE, "Redstone & Drops", "Click to open Redstone & drops"));
        inv.setItem(16, createCategoryButton(Material.AMETHYST_SHARD, "Valuables", "Click to open Valuables"));

        player.openInventory(inv);
    }

    private void openCategoryGui(Player player, String category) {
        ShopMenuHolder holder = new ShopMenuHolder(category);
        Inventory inv = Bukkit.createInventory(holder, 27, Component.text("Shop - " + category, NamedTextColor.GOLD));
        holder.setInventory(inv);

        switch (category) {
            case "Tools & Gear" -> {
                inv.setItem(11, createShopItem(Material.DIAMOND_PICKAXE, 1, 250.0));
                inv.setItem(13, createShopItem(Material.DIAMOND_SWORD, 1, 200.0));
                inv.setItem(15, createShopItem(Material.SHIELD, 1, 100.0));
            }
            case "Blocks" -> {
                inv.setItem(11, createShopItem(Material.END_STONE, 16, 40.0));
                inv.setItem(13, createShopItem(Material.OBSIDIAN, 8, 80.0));
                inv.setItem(15, createShopItem(Material.OAK_PLANKS, 32, 20.0));
            }
            case "Nether & Raid" -> {
                inv.setItem(11, createShopItem(Material.NETHERRACK, 32, 20.0));
                inv.setItem(13, createShopItem(Material.GLOWSTONE, 8, 60.0));
                inv.setItem(15, createShopItem(Material.RESPAWN_ANCHOR, 1, 300.0));
            }
            case "Combat & Totems" -> {
                inv.setItem(11, createShopItem(Material.TOTEM_OF_UNDYING, 1, 500.0));
                inv.setItem(13, createShopItem(Material.END_CRYSTAL, 4, 160.0));
                inv.setItem(15, createShopItem(Material.GOLDEN_APPLE, 4, 120.0));
            }
            case "Food" -> {
                inv.setItem(11, createShopItem(Material.COOKED_BEEF, 16, 30.0));
                inv.setItem(13, createShopItem(Material.ENCHANTED_GOLDEN_APPLE, 1, 800.0));
                inv.setItem(15, createShopItem(Material.GOLDEN_CARROT, 16, 45.0));
            }
            case "Redstone & Drops" -> {
                inv.setItem(11, createShopItem(Material.REDSTONE, 16, 35.0));
                inv.setItem(13, createShopItem(Material.GUNPOWDER, 16, 50.0));
                inv.setItem(15, createShopItem(Material.ENDER_PEARL, 8, 90.0));
            }
            default -> {
                inv.setItem(11, createShopItem(Material.AMETHYST_SHARD, 8, 70.0));
                inv.setItem(13, createShopItem(Material.DIAMOND, 4, 180.0));
                inv.setItem(15, createShopItem(Material.EMERALD, 8, 140.0));
            }
        }

        ItemStack back = new ItemStack(Material.ARROW, 1);
        ItemMeta backMeta = back.getItemMeta();
        if (backMeta != null) {
            backMeta.displayName(Component.text("Back to Categories", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false));
            back.setItemMeta(backMeta);
        }
        inv.setItem(22, back);

        player.openInventory(inv);
    }

    private ItemStack createCategoryButton(Material icon, String title, String hint) {
        ItemStack item = new ItemStack(icon, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text(title, NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
            meta.lore(List.of(
                    Component.text(hint, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)
            ));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack createShopItem(Material material, int amount, double price) {
        ItemStack item = new ItemStack(material, amount);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text(formatName(material.name()) + " x" + amount, NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false));
            meta.lore(List.of(
                    Component.text("Price: $" + String.format(Locale.US, "%.2f", price), NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false),
                    Component.text("Click to buy", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false)
            ));
            item.setItemMeta(meta);
        }
        return item;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onShopInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof ShopMenuHolder holder)) {
            return;
        }

        event.setCancelled(true);
        if (event.getClickedInventory() == null || !event.getClickedInventory().equals(top)) {
            return;
        }

        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || clicked.getType() == Material.AIR) {
            return;
        }

        if ("MAIN".equals(holder.category)) {
            String title = switch (event.getRawSlot()) {
                case 10 -> "Tools & Gear";
                case 11 -> "Blocks";
                case 12 -> "Nether & Raid";
                case 13 -> "Combat & Totems";
                case 14 -> "Food";
                case 15 -> "Redstone & Drops";
                case 16 -> "Valuables";
                default -> null;
            };
            if (title != null) {
                openCategoryGui(player, title);
            }
            return;
        }

        if (event.getRawSlot() == 22 && clicked.getType() == Material.ARROW) {
            openMainShopGui(player);
            return;
        }

        double price = getPriceForSlot(holder.category, event.getRawSlot());
        int amount = getAmountForSlot(holder.category, event.getRawSlot());
        if (price <= 0.0 || amount <= 0) {
            return;
        }

        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "eco take " + player.getName() + " " + String.format(Locale.US, "%.2f", price));
        ItemStack purchased = new ItemStack(clicked.getType(), amount);
        giveItemAtFeetIfFull(player, purchased);
        player.sendMessage(Component.text("Bought " + amount + "x " + formatName(clicked.getType().name()) + " for $" + String.format(Locale.US, "%.2f", price), NamedTextColor.GREEN));
    }

    private int getAmountForSlot(String category, int slot) {
        return switch (category) {
            case "Blocks", "Nether & Raid" -> switch (slot) {
                case 11 -> 16;
                case 13 -> 8;
                case 15 -> 32;
                default -> 0;
            };
            case "Combat & Totems" -> switch (slot) {
                case 11 -> 1;
                case 13, 15 -> 4;
                default -> 0;
            };
            case "Food", "Redstone & Drops" -> switch (slot) {
                case 11, 15 -> 16;
                case 13 -> ("Food".equals(category) ? 1 : 8);
                default -> 0;
            };
            case "Valuables" -> switch (slot) {
                case 11, 15 -> 8;
                case 13 -> 4;
                default -> 0;
            };
            default -> (slot == 11 || slot == 13 || slot == 15) ? 1 : 0;
        };
    }

    private double getPriceForSlot(String category, int slot) {
        return switch (category) {
            case "Tools & Gear" -> switch (slot) {
                case 11 -> 250.0;
                case 13 -> 200.0;
                case 15 -> 100.0;
                default -> 0.0;
            };
            case "Blocks" -> switch (slot) {
                case 11 -> 40.0;
                case 13 -> 80.0;
                case 15 -> 20.0;
                default -> 0.0;
            };
            case "Nether & Raid" -> switch (slot) {
                case 11 -> 20.0;
                case 13 -> 60.0;
                case 15 -> 300.0;
                default -> 0.0;
            };
            case "Combat & Totems" -> switch (slot) {
                case 11 -> 500.0;
                case 13 -> 160.0;
                case 15 -> 120.0;
                default -> 0.0;
            };
            case "Food" -> switch (slot) {
                case 11 -> 30.0;
                case 13 -> 800.0;
                case 15 -> 45.0;
                default -> 0.0;
            };
            case "Redstone & Drops" -> switch (slot) {
                case 11 -> 35.0;
                case 13 -> 50.0;
                case 15 -> 90.0;
                default -> 0.0;
            };
            case "Valuables" -> switch (slot) {
                case 11 -> 70.0;
                case 13 -> 180.0;
                case 15 -> 140.0;
                default -> 0.0;
            };
            default -> 0.0;
        };
    }

    private String formatName(String raw) {
        String[] parts = raw.toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (!part.isEmpty()) {
                sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1)).append(" ");
            }
        }
        return sb.toString().trim();
    }

    private static final class ShopMenuHolder implements InventoryHolder {
        private final String category;
        private Inventory inventory;

        private ShopMenuHolder(String category) {
            this.category = category;
        }

        private void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
