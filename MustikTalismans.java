package me.mustik.talisman;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MustikTalismans extends JavaPlugin implements Listener {

    private NamespacedKey idKey;
    private NamespacedKey autoOffKey;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        idKey = new NamespacedKey(this, "id");
        autoOffKey = new NamespacedKey(this, "auto_off");
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this,
                () -> Bukkit.getOnlinePlayers().forEach(p -> {
                    if (!p.getPersistentDataContainer().has(autoOffKey)) refill(p);
                    applyEffects(p);
                }), 20L, 10L);
    }

    private String idOf(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
    }

    private void applyEffects(Player p) {
        if (p.isDead()) return;
        String id = idOf(p.getInventory().getItemInOffHand());
        if (id == null) return;
        ConfigurationSection s = getConfig().getConfigurationSection("items." + id);
        if (s == null) return;

        List<String> lines = new ArrayList<>(s.getStringList("buffs"));
        lines.addAll(s.getStringList("debuffs"));
        for (String line : lines) {
            PotionEffect effect = parse(line);
            if (effect == null) continue;
            PotionEffect current = p.getPotionEffect(effect.getType());
            // не обновляем слишком часто, иначе регенерация и яд срабатывают чаще обычного
            if (current == null || current.getAmplifier() < effect.getAmplifier()
                    || (!current.isInfinite() && current.getDuration() <= 30)) {
                p.addPotionEffect(effect);
            }
        }
    }

    private PotionEffect parse(String line) {
        String[] parts = line.toLowerCase(Locale.ROOT).split(":");
        if (parts.length != 2 || !parts[0].matches("[a-z_]+") || !parts[1].matches("[1-9]")) return null;
        PotionEffectType type = Registry.EFFECT.get(NamespacedKey.minecraft(parts[0]));
        if (type == null) return null;
        // ночное зрение мигает, если осталось меньше 10 секунд
        int ticks = type.equals(PotionEffectType.NIGHT_VISION) ? 300 : 100;
        return new PotionEffect(type, ticks, Integer.parseInt(parts[1]) - 1, true, false, true);
    }

    private ItemStack create(String id) {
        ConfigurationSection s = getConfig().getConfigurationSection("items." + id);
        if (s == null) return null;
        boolean totem = !"sphere".equalsIgnoreCase(s.getString("type"));
        ItemStack item = new ItemStack(totem ? Material.TOTEM_OF_UNDYING : Material.PLAYER_HEAD);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(text(s.getString("name", id), NamedTextColor.GOLD));
        List<Component> lore = new ArrayList<>();
        s.getStringList("buffs").forEach(line -> lore.add(text("+ " + line, NamedTextColor.GREEN)));
        s.getStringList("debuffs").forEach(line -> lore.add(text("- " + line, NamedTextColor.RED)));
        lore.add(text("Держи во второй руке", NamedTextColor.GRAY));
        meta.lore(lore);
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, id);
        item.setItemMeta(meta);
        return item;
    }

    private Component text(String value, NamedTextColor color) {
        return Component.text(value, color).decoration(TextDecoration.ITALIC, false);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("autototem")) {
            if (!(sender instanceof Player p)) return true;
            var data = p.getPersistentDataContainer();
            if (data.has(autoOffKey)) {
                data.remove(autoOffKey);
                p.sendMessage(Component.text("Авто-тотем включён.", NamedTextColor.GREEN));
            } else {
                data.set(autoOffKey, PersistentDataType.BYTE, (byte) 1);
                p.sendMessage(Component.text("Авто-тотем выключен.", NamedTextColor.RED));
            }
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("list")) {
            ConfigurationSection items = getConfig().getConfigurationSection("items");
            sender.sendMessage(items == null ? "Пусто." : String.join(", ", items.getKeys(false)));
            return true;
        }
        if (args.length != 3 || !args[0].equalsIgnoreCase("give")) return false;
        Player target = Bukkit.getPlayerExact(args[1]);
        ItemStack item = args[2].matches("[A-Za-z0-9_-]+") ? create(args[2].toLowerCase(Locale.ROOT)) : null;
        if (target == null || item == null) {
            sender.sendMessage("Нет такого игрока или талисмана.");
            return true;
        }
        target.getInventory().addItem(item).values()
                .forEach(left -> target.getWorld().dropItemNaturally(target.getLocation(), left));
        sender.sendMessage("Выдано.");
        return true;
    }

    // ---------- авто-тотем ----------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTotem(EntityResurrectEvent e) {
        if (!(e.getEntity() instanceof Player p) || p.getPersistentDataContainer().has(autoOffKey)) return;
        getServer().getScheduler().runTask(this, () -> refill(p));
    }

    private void refill(Player p) {
        PlayerInventory inv = p.getInventory();
        if (!p.isOnline() || p.isDead() || !inv.getItemInOffHand().getType().isAir()) return;
        int found = -1;
        for (int i = 0; i < 36; i++) {
            ItemStack item = inv.getItem(i);
            if (item == null || item.getType() != Material.TOTEM_OF_UNDYING || i == inv.getHeldItemSlot()) continue;
            found = i;
            if (idOf(item) == null) break; // сначала тратим обычные тотемы
        }
        if (found == -1) return;
        inv.setItemInOffHand(inv.getItem(found));
        inv.setItem(found, null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (idOf(e.getItemInHand()) != null) e.setCancelled(true);
    }
}
