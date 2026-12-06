package me.soulsplitter;

import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.event.NPCDeathEvent;
import net.citizensnpcs.api.event.NPCRemoveEvent;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.trait.trait.Equipment;
import net.citizensnpcs.api.trait.trait.Equipment.EquipmentSlot;
import net.citizensnpcs.trait.SkinTrait;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class SoulsplitterGlitch extends JavaPlugin implements Listener {

    private NamespacedKey swordKey;
    private File dataFile;

    /** victim UUID -> Citizens NPC id of their body */
    private final Map<UUID, Integer> souls = new HashMap<>();
    /** victim UUID -> where their body died (soul was offline when it happened) */
    private final Map<UUID, Location> pending = new HashMap<>();

    @Override
    public void onEnable() {
        if (getServer().getPluginManager().getPlugin("Citizens") == null) {
            getLogger().severe("Citizens is required! Disabling.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        swordKey = new NamespacedKey(this, "soulsplitter_glitch");
        dataFile = new File(getDataFolder(), "data.yml");
        loadData();
        getServer().getPluginManager().registerEvents(this, this);
    }

    // ------------------------------------------------------------------ sword

    private ItemStack createSword() {
        ItemStack sword = new ItemStack(Material.NETHERITE_SWORD);
        ItemMeta meta = sword.getItemMeta();
        meta.displayName(Component.text("Soulsplitter ", NamedTextColor.AQUA)
                .append(Component.text("Glitch", NamedTextColor.LIGHT_PURPLE, TextDecoration.OBFUSCATED))
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                Component.text("Splits the victim into", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("a soul and a body.", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("Kill the body, kill the soul.", NamedTextColor.DARK_PURPLE).decoration(TextDecoration.ITALIC, false)));
        meta.setEnchantmentGlintOverride(true);
        meta.setUnbreakable(true);
        meta.getPersistentDataContainer().set(swordKey, PersistentDataType.BYTE, (byte) 1);
        sword.setItemMeta(meta);
        return sword;
    }

    private boolean isSword(ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(swordKey, PersistentDataType.BYTE);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        Player target;
        if (args.length > 0) {
            target = Bukkit.getPlayerExact(args[0]);
            if (target == null) {
                sender.sendMessage(Component.text("Player not found.", NamedTextColor.RED));
                return true;
            }
        } else if (sender instanceof Player p) {
            target = p;
        } else {
            sender.sendMessage("Usage: /soulsplitter <player>");
            return true;
        }
        target.getInventory().addItem(createSword());
        sender.sendMessage(Component.text("Gave Soulsplitter Glitch to " + target.getName(), NamedTextColor.AQUA));
        return true;
    }

    // ------------------------------------------------------------------ split

    @EventHandler(ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Player attacker)) return;
        if (!(e.getEntity() instanceof Player victim)) return;
        if (CitizensAPI.getNPCRegistry().isNPC(victim)) return;          // bodies take normal damage
        if (!isSword(attacker.getInventory().getItemInMainHand())) return;
        if (souls.containsKey(victim.getUniqueId())) return;             // already split

        e.setCancelled(true);
        split(victim);
    }

    private void split(Player victim) {
        Location loc = victim.getLocation();
        PlayerInventory inv = victim.getInventory();

        NPC npc = CitizensAPI.getNPCRegistry().createNPC(EntityType.PLAYER, victim.getName());
        npc.getOrAddTrait(SkinTrait.class).setSkinName(victim.getName());

        Equipment eq = npc.getOrAddTrait(Equipment.class);
        eq.set(EquipmentSlot.HELMET, inv.getHelmet());
        eq.set(EquipmentSlot.CHESTPLATE, inv.getChestplate());
        eq.set(EquipmentSlot.LEGGINGS, inv.getLeggings());
        eq.set(EquipmentSlot.BOOTS, inv.getBoots());
        eq.set(EquipmentSlot.HAND, inv.getItemInMainHand());
        eq.set(EquipmentSlot.OFF_HAND, inv.getItemInOffHand());

        npc.setProtected(false); // body can be hurt and killed
        npc.spawn(loc);          // no navigation/AI added -> body just stands there

        if (npc.getEntity() instanceof LivingEntity body) {
            double max = body.getAttribute(Attribute.MAX_HEALTH).getValue();
            body.setHealth(Math.max(1.0, Math.min(victim.getHealth(), max)));
        }

        souls.put(victim.getUniqueId(), npc.getId());
        saveData();

        victim.setGameMode(GameMode.SPECTATOR);
        loc.getWorld().spawnParticle(Particle.SOUL, loc.clone().add(0, 1, 0), 40, 0.3, 0.6, 0.3, 0.05);
        loc.getWorld().playSound(loc, Sound.PARTICLE_SOUL_ESCAPE, 1f, 0.8f);
        victim.sendMessage(Component.text("Your soul has been split from your body! Don't let it die...", NamedTextColor.AQUA));
    }

    // ---------------------------------------------------------- body dies

    @EventHandler
    public void onBodyDeath(NPCDeathEvent e) {
        UUID owner = ownerOf(e.getNPC());
        if (owner == null) return;

        souls.remove(owner);
        saveData();

        Location bodyLoc = e.getNPC().getStoredLocation();
        killSoul(owner, bodyLoc);
    }

    /** If someone removes the body some other way (/npc remove), free the soul instead of leaving it stuck. */
    @EventHandler
    public void onBodyRemoved(NPCRemoveEvent e) {
        UUID owner = ownerOf(e.getNPC());
        if (owner == null) return;

        souls.remove(owner);
        saveData();

        Player p = Bukkit.getPlayer(owner);
        if (p != null) {
            p.teleport(e.getNPC().getStoredLocation());
            p.setGameMode(GameMode.SURVIVAL);
        }
    }

    private void killSoul(UUID owner, Location bodyLoc) {
        Player p = Bukkit.getPlayer(owner);
        if (p == null) {
            pending.put(owner, bodyLoc);
            saveData();
            return;
        }
        // Move the soul to the body so items drop there, then kill normally
        // (respects keepInventory, death messages, etc.)
        p.teleport(bodyLoc);
        p.setGameMode(GameMode.SURVIVAL);
        p.setHealth(0);
    }

    private UUID ownerOf(NPC npc) {
        for (Map.Entry<UUID, Integer> en : souls.entrySet()) {
            if (en.getValue() == npc.getId()) return en.getKey();
        }
        return null;
    }

    // ------------------------------------------------------------------ join

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();

        Location pendingLoc = pending.remove(id);
        if (pendingLoc != null) {                 // body died while they were offline
            saveData();
            Bukkit.getScheduler().runTask(this, () -> {
                p.teleport(pendingLoc);
                p.setGameMode(GameMode.SURVIVAL);
                p.setHealth(0);
            });
            return;
        }

        Integer npcId = souls.get(id);
        if (npcId == null) return;

        NPC npc = CitizensAPI.getNPCRegistry().getById(npcId);
        if (npc == null) {                        // body vanished (e.g. Citizens data wiped) -> free the soul
            souls.remove(id);
            saveData();
            p.setGameMode(GameMode.SURVIVAL);
        } else {
            p.setGameMode(GameMode.SPECTATOR);
        }
    }

    // ------------------------------------------------------------------ data

    private void loadData() {
        if (!dataFile.exists()) return;
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(dataFile);
        if (cfg.isConfigurationSection("souls")) {
            for (String key : cfg.getConfigurationSection("souls").getKeys(false)) {
                souls.put(UUID.fromString(key), cfg.getInt("souls." + key));
            }
        }
        if (cfg.isConfigurationSection("pending")) {
            for (String key : cfg.getConfigurationSection("pending").getKeys(false)) {
                Location l = cfg.getLocation("pending." + key);
                if (l != null) pending.put(UUID.fromString(key), l);
            }
        }
    }

    private void saveData() {
        YamlConfiguration cfg = new YamlConfiguration();
        souls.forEach((k, v) -> cfg.set("souls." + k, v));
        pending.forEach((k, v) -> cfg.set("pending." + k, v));
        try {
            getDataFolder().mkdirs();
            cfg.save(dataFile);
        } catch (IOException ex) {
            getLogger().warning("Could not save data.yml: " + ex.getMessage());
        }
    }
}
