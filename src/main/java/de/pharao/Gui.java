package de.pharao;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Menue (/pharao) und Urteils-Roulette. */
public class Gui {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    public static Component c(String s) {
        return LEGACY.deserialize(s).decoration(TextDecoration.ITALIC, false);
    }

    public static ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(c(name));
        if (lore.length > 0) {
            List<Component> l = new ArrayList<>();
            for (String s : lore) l.add(c(s));
            meta.lore(l);
        }
        it.setItemMeta(meta);
        return it;
    }

    public static class MenuHolder implements InventoryHolder {
        private Inventory inv;
        @Override public Inventory getInventory() { return inv; }
    }

    public static class RouletteHolder implements InventoryHolder {
        private Inventory inv;
        @Override public Inventory getInventory() { return inv; }
    }

    // ---------- Menue-Layout ----------
    // Spalte 1: Steuerung | Spalten 3-5: Zeiten & Welt | Spalte 7: Optionen
    private static final int S_START = 10, S_SKIP = 19, S_STOP = 28, S_STATUS = 37, S_CLOSE = 53;

    private static final String[] KEYS  = {"first-wait-minutes", "hunt-minutes", "pause-minutes", "pause-grow-minutes", "border-end"};
    private static final String[] NAMES = {"Stille vor dem Urteil", "Dauer der Jagd", "Pause zwischen Jagden", "Pausen-Zuwachs", "Border-Ziel"};
    private static final String[] DESCS = {"Zeit bis zum ersten Urteil", "So lange darfst du jagen", "Ruhe nach jeder Jagd", "Pause wird jede Runde laenger", "Groesse der Wueste nach dem Start"};
    private static final String[] UNITS = {"Min", "Min", "Min", "Min", "Bloecke"};
    private static final Material[] ICONS = {Material.CLOCK, Material.COMPASS, Material.SAND, Material.GOLD_INGOT, Material.SANDSTONE};
    private static final int[] STEP = {1, 1, 1, 1, 100};
    private static final int[] MIN  = {1, 1, 1, 0, 100};
    private static final int[] MAX  = {60, 60, 60, 30, 10000};

    private static final int[] TOG_SLOTS = {16, 25, 34, 43};
    private static final String[] TOG_KEYS  = {"distance", "kill-display", "curse-ban", "teleport-start"};
    private static final String[] TOG_NAMES = {"Distanzanzeige", "Kill-Show", "Fluch-Bann", "Start-Teleport"};
    private static final String[] TOG_DESCS = {"Entfernung zum Opfer in der Actionbar", "Grosse Show bei erlegter Beute", "Wer sein Opfer verfehlt, wird gebannt", "Alle werden beim Start zu dir geholt"};

    private final Pharao plugin;
    private final Game game;
    private final Map<UUID, ItemStack> heads = new HashMap<>();

    public Gui(Pharao plugin, Game game) {
        this.plugin = plugin;
        this.game = game;
    }

    public void clearCache() { heads.clear(); }

    public void openMenu(Player p) {
        MenuHolder h = new MenuHolder();
        Inventory inv = Bukkit.createInventory(h, 54, c("&6✦ &e&lPharao &6✦ &8| &7Steuerung"));
        h.inv = inv;
        fillMenu(inv);
        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.7f, 1.2f);
    }

    public void fillMenu(Inventory inv) {
        FileConfiguration cfg = plugin.getConfig();
        ItemStack black = item(Material.BLACK_STAINED_GLASS_PANE, " ");
        ItemStack gold = item(Material.YELLOW_STAINED_GLASS_PANE, " ");

        for (int i = 0; i < 54; i++) inv.setItem(i, black);
        for (int i = 0; i < 9; i++) { inv.setItem(i, gold); inv.setItem(45 + i, gold); }
        for (int r = 1; r <= 4; r++) { inv.setItem(r * 9 + 2, gold); inv.setItem(r * 9 + 6, gold); }

        // Ueberschriften
        inv.setItem(1, item(Material.GOLD_INGOT, "&6&l✦ Steuerung ✦", "&7Spiel starten, stoppen, ueberspringen"));
        inv.setItem(4, item(Material.SUNFLOWER, "&6&l✦ Zeiten & Wueste ✦", "&7Wie lange dauert was?"));
        inv.setItem(7, item(Material.ENDER_EYE, "&6&l✦ Optionen ✦", "&7Ein- und ausschalten"));

        // Steuerung
        boolean idle = game.getPhase() == Game.Phase.IDLE;
        inv.setItem(S_START, idle
                ? item(Material.EMERALD_BLOCK, "&a&l✦ Spiel starten", "&7Alle ausser Zuschauern spielen mit.", "", "&eKlicken zum Starten")
                : item(Material.GRAY_CONCRETE, "&8✦ Spiel laeuft bereits"));
        inv.setItem(S_SKIP, item(Material.SPECTRAL_ARROW, "&e» Phase ueberspringen", "&7Springt zur naechsten Phase.", "", "&eKlicken"));
        inv.setItem(S_STOP, item(Material.REDSTONE_BLOCK, "&c✖ Spiel beenden", "&7Bricht alles ab und setzt die Border zurueck.", "", "&eKlicken"));
        inv.setItem(S_STATUS, item(Material.PAPER, "&6✦ Status",
                "&7Phase: &e" + game.getPhase().label,
                "&7Pharaonen im Rennen: &e" + game.aliveCount(),
                "&7Abgeschlossene Jagden: &e" + game.getHuntsDone()));

        // Zahlen-Einstellungen: [-] [Wert] [+]
        for (int i = 0; i < KEYS.length; i++) {
            int base = (i + 1) * 9;
            int val = cfg.getInt(KEYS[i]);
            inv.setItem(base + 3, item(Material.RED_STAINED_GLASS_PANE, "&c- " + STEP[i], "&7Shift-Klick: - " + (STEP[i] * 5)));
            inv.setItem(base + 4, item(ICONS[i], "&6" + NAMES[i], "&e" + val + " " + UNITS[i], "", "&8" + DESCS[i]));
            inv.setItem(base + 5, item(Material.LIME_STAINED_GLASS_PANE, "&a+ " + STEP[i], "&7Shift-Klick: + " + (STEP[i] * 5)));
        }

        // Schalter
        for (int i = 0; i < TOG_SLOTS.length; i++) {
            boolean on = cfg.getBoolean(TOG_KEYS[i]);
            inv.setItem(TOG_SLOTS[i], item(on ? Material.LIME_DYE : Material.GRAY_DYE,
                    "&6" + TOG_NAMES[i] + " &8» " + (on ? "&aAN" : "&cAUS"),
                    "&7" + TOG_DESCS[i], "", "&eKlicken zum Umschalten"));
        }

        inv.setItem(S_CLOSE, item(Material.BARRIER, "&c✖ Schliessen"));
    }

    public void click(Player p, int slot, boolean shift) {
        FileConfiguration cfg = plugin.getConfig();
        Inventory top = p.getOpenInventory().getTopInventory();

        if (slot == S_CLOSE) {
            Bukkit.getScheduler().runTask(plugin, () -> p.closeInventory());
            return;
        }
        if (slot == S_START) {
            String err = game.start(p);
            if (err != null) p.sendMessage(c(Game.PREFIX + "&c" + err));
            Bukkit.getScheduler().runTask(plugin, () -> p.closeInventory());
            return;
        }
        if (slot == S_SKIP) {
            String err = game.skip();
            if (err != null) p.sendMessage(c(Game.PREFIX + "&c" + err));
        } else if (slot == S_STOP) {
            game.stop();
            p.sendMessage(c(Game.PREFIX + "Das Spiel wurde beendet."));
        } else {
            for (int i = 0; i < KEYS.length; i++) {
                int base = (i + 1) * 9;
                int dir = slot == base + 3 ? -1 : slot == base + 5 ? 1 : 0;
                if (dir == 0) continue;
                int v = cfg.getInt(KEYS[i]) + dir * STEP[i] * (shift ? 5 : 1);
                v = Math.max(MIN[i], Math.min(MAX[i], v));
                cfg.set(KEYS[i], v);
                plugin.saveConfig();
            }
            for (int i = 0; i < TOG_SLOTS.length; i++) {
                if (slot != TOG_SLOTS[i]) continue;
                cfg.set(TOG_KEYS[i], !cfg.getBoolean(TOG_KEYS[i]));
                plugin.saveConfig();
            }
        }
        fillMenu(top);
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
    }

    // ---------- Roulette ----------
    public static Inventory createRoulette() {
        RouletteHolder h = new RouletteHolder();
        Inventory inv = Bukkit.createInventory(h, 27, c("&6✦ &e&lDas Urteil des Pharao &6✦"));
        h.inv = inv;
        return inv;
    }

    public ItemStack head(UUID uid) {
        return heads.computeIfAbsent(uid, u -> {
            OfflinePlayer op = Bukkit.getOfflinePlayer(u);
            ItemStack it = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta m = (SkullMeta) it.getItemMeta();
            m.setOwningPlayer(op);
            String n = op.getName() == null ? "???" : op.getName();
            m.displayName(c("&6" + n));
            it.setItemMeta(m);
            return it;
        });
    }

    /** Zeigt 9 Koepfe der Folge ab Index f; Mitte (Slot 13) = seq[f+4]. */
    public void frame(Inventory inv, List<UUID> seq, int f) {
        Material pane = f % 2 == 0 ? Material.YELLOW_STAINED_GLASS_PANE : Material.ORANGE_STAINED_GLASS_PANE;
        ItemStack p = item(pane, " ");
        for (int i = 0; i < 9; i++) {
            inv.setItem(i, p);
            inv.setItem(18 + i, p);
        }
        inv.setItem(4, item(Material.GOLD_BLOCK, "&6▼"));
        inv.setItem(22, item(Material.GOLD_BLOCK, "&6▲"));
        for (int k = 0; k < 9; k++) inv.setItem(9 + k, head(seq.get(f + k)));
    }
}
