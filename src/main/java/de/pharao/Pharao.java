package de.pharao;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class Pharao extends JavaPlugin implements Listener {

    private Game game;
    private Gui gui;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        game = new Game(this);
        gui = new Gui(this, game);
        game.setGui(gui);
        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("Pharao erwacht.");
    }

    @Override
    public void onDisable() {
        if (game != null) game.stop();
    }

    // ---------- Befehl ----------
    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("pharao.admin")) {
            s.sendMessage(Gui.c(Game.PREFIX + "&cDazu fehlt dir die Berechtigung."));
            return true;
        }
        String sub = a.length == 0 ? "menu" : a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "menu" -> {
                if (s instanceof Player p) gui.openMenu(p);
                else s.sendMessage("Das Menue gibt es nur im Spiel.");
            }
            case "start" -> reply(s, game.start(s));
            case "stop" -> { game.stop(); s.sendMessage(Gui.c(Game.PREFIX + "Das Spiel wurde beendet.")); }
            case "skip" -> reply(s, game.skip());
            default -> s.sendMessage(Gui.c(Game.PREFIX + "Benutzung: &e/pharao [menu|start|stop|skip]"));
        }
        return true;
    }

    private void reply(CommandSender s, String err) {
        if (err != null) s.sendMessage(Gui.c(Game.PREFIX + "&c" + err));
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            for (String o : List.of("menu", "start", "stop", "skip"))
                if (o.startsWith(a[0].toLowerCase(Locale.ROOT))) out.add(o);
        }
        return out;
    }

    // ---------- Events ----------
    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;
        if (!game.isPeace() || !game.isAlive(victim.getUniqueId())) return;
        Player attacker = null;
        if (e.getDamager() instanceof Player direct) {
            attacker = direct;
        } else if (e.getDamager() instanceof Projectile proj && proj.getShooter() instanceof Player shooter) {
            attacker = shooter;
        }
        if (attacker == null) return;
        e.setCancelled(true);
        attacker.sendActionBar(Gui.c("&6☀ &eFriedenszeit &7- der Pharao duldet kein Blutvergiessen."));
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player v = e.getEntity();
        if (!game.isParticipant(v.getUniqueId())) return;
        e.deathMessage(null);
        game.onDeath(v, v.getKiller());
        if (game.isEliminated(v.getUniqueId())) game.spectatorLater(v);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        game.onQuit(e.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        game.onJoin(e.getPlayer());
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (game.isCompass(e.getItemDrop().getItemStack())) e.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        InventoryHolder h = e.getView().getTopInventory().getHolder();
        if (h instanceof Gui.RouletteHolder) {
            e.setCancelled(true);
        } else if (h instanceof Gui.MenuHolder) {
            e.setCancelled(true);
            if (e.getClickedInventory() == null || e.getClickedInventory() != e.getView().getTopInventory()) return;
            if (e.getWhoClicked() instanceof Player p) gui.click(p, e.getSlot(), e.isShiftClick());
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        InventoryHolder h = e.getView().getTopInventory().getHolder();
        if (h instanceof Gui.RouletteHolder || h instanceof Gui.MenuHolder) e.setCancelled(true);
    }
}
