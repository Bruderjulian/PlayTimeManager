package me.thegabro.playtimemanager;

import dev.jorel.commandapi.CommandAPI;
import dev.jorel.commandapi.CommandAPIBukkitConfig;
import dev.jorel.commandapi.CommandAPICommand;
import dev.jorel.commandapi.arguments.GreedyStringArgument;
import dev.jorel.commandapi.arguments.StringArgument;
import dev.jorel.commandapi.arguments.ArgumentSuggestions;
import me.thegabro.playtimemanager.Commands.*;
import me.thegabro.playtimemanager.Commands.PlayTimeCommandManager.PlayTimeAddTime;
import me.thegabro.playtimemanager.Commands.PlayTimeCommandManager.PlayTimeRemoveTime;
import me.thegabro.playtimemanager.Commands.PlayTimeCommandManager.PlayTimeReset;
import me.thegabro.playtimemanager.Commands.PlayTimeCommandManager.PlaytimeCommand;
import me.thegabro.playtimemanager.Customizations.CommandsConfiguration;
import me.thegabro.playtimemanager.Customizations.GUIsConfiguration;
import me.thegabro.playtimemanager.Customizations.PlaytimeFormats.PlaytimeFormatsConfiguration;
import me.thegabro.playtimemanager.Database.DatabaseHandler;
import me.thegabro.playtimemanager.Web.WebServer;
import me.thegabro.playtimemanager.Commands.PlaytimeWeb;
import me.thegabro.playtimemanager.Database.LogFilter;
import me.thegabro.playtimemanager.Database.Migration.DatabaseMigration;
import me.thegabro.playtimemanager.Events.ChatEventManager;
import me.thegabro.playtimemanager.Events.JoinEventManager;
import me.thegabro.playtimemanager.Events.QuitEventManager;
import me.thegabro.playtimemanager.ExternalPluginSupport.AFKManager;
import me.thegabro.playtimemanager.ExternalPluginSupport.LuckPerms.LuckPermsManager;
import me.thegabro.playtimemanager.ExternalPluginSupport.PlaceHolders.PlayTimePlaceHolders;
import me.thegabro.playtimemanager.GUIs.Goals.AllGoalsGui;
import me.thegabro.playtimemanager.GUIs.Goals.GoalRequirementsGui;
import me.thegabro.playtimemanager.GUIs.Goals.GoalRewardsGui;
import me.thegabro.playtimemanager.GUIs.Goals.GoalSettingsGui;
import me.thegabro.playtimemanager.GUIs.JoinStreak.AllJoinStreakRewardsGui;
import me.thegabro.playtimemanager.GUIs.JoinStreak.JoinStreakRewardPrizesGui;
import me.thegabro.playtimemanager.GUIs.JoinStreak.JoinStreakRewardSettingsGui;
import me.thegabro.playtimemanager.GUIs.Misc.ConfirmationGui;
import me.thegabro.playtimemanager.Goals.GoalsManager;
import me.thegabro.playtimemanager.Journal.JournalManager;
import me.thegabro.playtimemanager.JoinStreaks.ManagingClasses.JoinStreaksManager;
import me.thegabro.playtimemanager.JoinStreaks.ManagingClasses.RewardRegistry;
import me.thegabro.playtimemanager.Updates.UpdateManager;
import me.thegabro.playtimemanager.Users.DBUsersManager;
import me.thegabro.playtimemanager.Users.OnlineUser;
import me.thegabro.playtimemanager.Users.OnlineUsersManager;
import net.luckperms.api.LuckPerms;
import org.bukkit.Bukkit;
import org.bukkit.Statistic;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

@SuppressWarnings("ResultOfMethodCallIgnored")
public class PlayTimeManager extends JavaPlugin {

    private static PlayTimeManager instance;
    private Configuration config;
    private DatabaseHandler databaseHandler;
    private WebServer webServer;
    private boolean permissionsManagerConfigured;
    private boolean placeholdersapiConfigured;
    private OnlineUsersManager onlineUsersManager;
    private DBUsersManager dbUsersManager;
    private JoinStreaksManager joinStreaksManager;
    private SessionManager sessionManager;
    private String configuredPlugin;
    private final String CURRENT_CONFIG_VERSION = "4.6";

    @Override
    public void onLoad() {
        CommandAPI.onLoad(new CommandAPIBukkitConfig(this).silentLogs(true));
    }

    @Override
    public void onEnable() {
        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }

        instance = this;
        CommandAPI.onEnable();

        LogFilter.registerFilter();

        config = Configuration.getInstance(this, this.getDataFolder(), "config", true, true);

        UpdateManager updateManager = UpdateManager.getInstance();
        updateManager.initialize();

        if (config.getString("config-version", null) == null || !config.getString("config-version", null).equals(CURRENT_CONFIG_VERSION)) {
            try {
                this.databaseHandler = DatabaseHandler.getInstance();
            } catch (Exception e) {
                getLogger().severe("Failed to initialize database for version update: " + e.getMessage());
                Bukkit.getPluginManager().disablePlugin(this);
                return;
            }

            boolean success = updateManager.performVersionUpdate(config.getString("config-version", null), CURRENT_CONFIG_VERSION);

            if (!success) {
                Bukkit.getPluginManager().disablePlugin(this);
                return;
            }
        }

        DatabaseMigration migration = new DatabaseMigration(this);
        if (!migration.checkAndExecuteMigration())
            getLogger().warning("Migration failed but continuing with source database");

        try {
            DatabaseHandler.resetInstance();
            this.databaseHandler = DatabaseHandler.getInstance();
            Utils.consoleLog("Database initialized successfully");
        } catch (Exception e) {
            getLogger().severe("CRITICAL: Failed to initialize database connection!");
            getLogger().severe("Error: " + e.getMessage());
            getLogger().severe("Plugin will now disable. Please check your database configuration.");
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        PlaytimeFormatsConfiguration playtimeFormatsConfiguration = PlaytimeFormatsConfiguration.getInstance();
        playtimeFormatsConfiguration.initialize(this);

        GUIsConfiguration guiConfig = GUIsConfiguration.getInstance();
        guiConfig.initialize(this);

        CommandsConfiguration commandsConfig = CommandsConfiguration.getInstance();
        commandsConfig.initialize(this);

        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new PlayTimePlaceHolders().register();
            placeholdersapiConfigured = true;
        } else {
            placeholdersapiConfigured = false;
        }

        permissionsManagerConfigured = checkPermissionsPlugin();
        AFKManager.getInstance().initialize(this);

        GoalsManager goalsManager = GoalsManager.getInstance();
        goalsManager.initialize(this);
        Utils.consoleLog("Loaded " + goalsManager.getGoals().size() + " goal(s)");

        onlineUsersManager = OnlineUsersManager.getInstance();
        dbUsersManager = DBUsersManager.getInstance();

        joinStreaksManager = JoinStreaksManager.getInstance();
        joinStreaksManager.initialize();
        joinStreaksManager.onServerReload();
        Utils.consoleLog("Loaded " + RewardRegistry.getInstance().getRewards().size() + " join streak reward(s)");

        getServer().getPluginManager().registerEvents(new QuitEventManager(), this);
        getServer().getPluginManager().registerEvents(new JoinEventManager(), this);
        getServer().getPluginManager().registerEvents(ChatEventManager.getInstance(), this);

        Bukkit.getPluginManager().registerEvents(new AllGoalsGui(), this);
        Bukkit.getPluginManager().registerEvents(new GoalSettingsGui(), this);
        Bukkit.getPluginManager().registerEvents(new GoalRewardsGui(), this);
        Bukkit.getPluginManager().registerEvents(new GoalRequirementsGui(), this);
        Bukkit.getPluginManager().registerEvents(new ConfirmationGui(), this);
        Bukkit.getPluginManager().registerEvents(new JoinStreakRewardSettingsGui(), this);
        Bukkit.getPluginManager().registerEvents(new AllJoinStreakRewardsGui(), this);
        Bukkit.getPluginManager().registerEvents(new JoinStreakRewardPrizesGui(), this);

        registerCommands();

        onlineUsersManager.initialize();
        dbUsersManager.updateTopPlayersFromDB();

        sessionManager = new SessionManager();

        if (config.getBoolean("web.enabled", false)) {
            try {
                webServer = new WebServer(this);
                webServer.start();
            } catch (Exception e) {
                webServer = null;
                getLogger().log(java.util.logging.Level.SEVERE, "Could not start the web dashboard", e);
            }
        }

        Utils.consoleLog("has been enabled!");
    }

    private void registerCommands() {
        registerPlaytimeCommandAPI();
        Objects.requireNonNull(getCommand("playtimetop")).setExecutor(new PlaytimeTop() {});
    }

    private void registerPlaytimeCommandAPI() {
        CommandsConfiguration configCmd = CommandsConfiguration.getInstance();
        List<String> resetOptions = Arrays.asList("playtime", "server_playtime", "last_seen", "first_join", "joinstreak", "joinstreak_rewards", "goals", "journal", "everything");

        CommandAPICommand playtime = new CommandAPICommand("playtime")
            .withPermission("playtime")
            .executes((sender, args) -> {
                if (!(sender instanceof Player)) {
                    sender.sendMessage(Utils.parseColors(Utils.withPrefix(configCmd.getString("must-be-player"))));
                    return;
                }
                new PlaytimeCommand(sender, null);
            });

        // /playtime add <player> <time>
        playtime.withSubcommand(new CommandAPICommand("add")
            .withArguments(new StringArgument("player"))
            .withArguments(new GreedyStringArgument("time"))
            .executes((sender, args) -> {
                String targetPlayerName = (String) args.get("player");
                String timeStr = (String) args.get("time");
                if (targetPlayerName == null || timeStr == null) return;
                if (!sender.hasPermission("playtime.others.modify")) {
                    sender.sendMessage(Utils.parseColors(Utils.withPrefix(configCmd.getString("no-permission"))));
                    return;
                }
                new PlayTimeAddTime(sender, new String[]{targetPlayerName, "add", timeStr});
            })
        );
        playtime.withSubcommand(new CommandAPICommand("remove")
            .withArguments(new StringArgument("player"))
            .withArguments(new GreedyStringArgument("time"))
            .executes((sender, args) -> {
                String targetPlayerName = (String) args.get("player");
                String timeStr = (String) args.get("time");
                if (targetPlayerName == null || timeStr == null) return;
                if (!sender.hasPermission("playtime.others.modify")) {
                    sender.sendMessage(Utils.parseColors(Utils.withPrefix(configCmd.getString("no-permission"))));
                    return;
                }
                new PlayTimeRemoveTime(sender, new String[]{targetPlayerName, "remove", timeStr});
            })
        );
        playtime.withSubcommand(new CommandAPICommand("reset")
            .withArguments(new StringArgument("player"))
            .withArguments(new StringArgument("option").replaceSuggestions(ArgumentSuggestions.strings(resetOptions.toArray(new String[0]))))
            .executes((sender, args) -> {
                String targetPlayerName = (String) args.get("player");
                String option = (String) args.get("option");
                if (targetPlayerName == null || option == null) return;
                if ("*".equals(targetPlayerName)) {
                    if (!sender.hasPermission("playtime.others.modify.all")) {
                        sender.sendMessage(Utils.parseColors(Utils.withPrefix(configCmd.getString("no-permission-wildcard-reset"))));
                        return;
                    }
                    new PlayTimeReset(sender, new String[]{"*", "reset", option});
                    return;
                }
                if (!sender.hasPermission("playtime.others.modify")) {
                    sender.sendMessage(Utils.parseColors(Utils.withPrefix(configCmd.getString("no-permission"))));
                    return;
                }
                dbUsersManager.getUserFromNicknameAsyncWithContext(targetPlayerName, "playtime subcommand", user -> {
                    if (user == null) {
                        sender.sendMessage(Utils.parseColors(Utils.withPrefix(configCmd.getString("player-never-joined").replace("%PLAYER%", targetPlayerName))));
                        return;
                    }
                    Bukkit.getScheduler().runTask(this, () -> new PlayTimeReset(sender, new String[]{targetPlayerName, "reset", option}));
                });
            })
        );

        // stats/average/percentage <player> style? outline says "/playtime add/remove/reset/stats/average/percentage <player>"
        playtime.withSubcommand(new CommandAPICommand("stats")
            .withArguments(new StringArgument("player"))
            .executes((sender, args) -> new PlayTimeStats().onCommand(sender, null, "playtimestats", new String[]{String.valueOf(args.get("player"))}))
        );
        playtime.withSubcommand(new CommandAPICommand("average")
            .executes((sender, args) -> new PlaytimeAverage().onCommand(sender, null, "playtimeaverage", new String[]{}))
        );
        playtime.withSubcommand(new CommandAPICommand("percentage")
            .executes((sender, args) -> new PlaytimePercentage().onCommand(sender, null, "playtimepercentage", new String[]{}))
        );

        playtime.withSubcommand(new CommandAPICommand("goal")
            .executes((sender, args) -> new PlaytimeGoal().onCommand(sender, null, "playtimegoal", new String[]{}))
        );
        playtime.withSubcommand(new CommandAPICommand("attribute")
            .executes((sender, args) -> new PlayTimeAttributeCommand().onCommand(sender, null, "playtimeattribute", new String[]{}))
        );
        playtime.withSubcommand(new CommandAPICommand("journal")
            .executes((sender, args) -> new PlaytimeJournal().onCommand(sender, null, "playtimejournal", new String[]{}))
        );
        playtime.withSubcommand(new CommandAPICommand("joinstreak")
            .executes((sender, args) -> new PlayTimeJoinStreak().onCommand(sender, null, "playtimejoinstreak", new String[]{}))
        );
        playtime.withSubcommand(new CommandAPICommand("rewards")
            .executes((sender, args) -> new ClaimRewards().onCommand(sender, null, "claimrewards", new String[]{}))
        );

        playtime.withSubcommand(new CommandAPICommand("reload")
            .executes((sender, args) -> new PlaytimeReload().onCommand(sender, null, "playtimereload", new String[]{}))
        );
        playtime.withSubcommand(new CommandAPICommand("backup")
            .executes((sender, args) -> new PlayTimeBackup().onCommand(sender, null, "playtimebackup", new String[]{}))
        );
        playtime.withSubcommand(new CommandAPICommand("web")
            .executes((sender, args) -> new PlaytimeWeb().onCommand(sender, null, "playtimeweb", new String[]{}))
        );

        playtime.register();
    }

    @Override
    public void onDisable() {
        Utils.consoleLog("Saving player data...");
        Bukkit.getScheduler().cancelTasks(this);

        if (webServer != null) {
            webServer.stop();
            webServer = null;
        }

        if (onlineUsersManager != null) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                OnlineUser user = onlineUsersManager.getOnlineUser(player.getName());
                if (user != null) {
                    user.updateAllOnQuitSync(user.getPlayerInstance().getStatistic(Statistic.PLAY_ONE_MINUTE));
                    onlineUsersManager.removeOnlineUser(user);
                }
            }
            onlineUsersManager.stopSchedules();
        }

        JournalManager.getInstance().shutdown();

        if (joinStreaksManager != null) {
            joinStreaksManager.cleanUp();
        }

        HandlerList.unregisterAll(this);

        if (databaseHandler != null) {
            try { databaseHandler.close(); } catch (Exception ignored) {}
        }
        DatabaseHandler.resetInstance();

        CommandAPI.onDisable();
        Utils.consoleLog("has been disabled!");
    }

    public static PlayTimeManager getInstance() {
        return instance;
    }

    public WebServer getWebServer() {
        return webServer;
    }

    public Configuration getConfiguration() {
        return config;
    }

    public void setConfiguration(Configuration config) {
        this.config = config;
    }

    public LuckPerms getLuckPermsApi() {
        return LuckPermsManager.getInstance(this).getLuckPermsApi();
    }

    public boolean isPermissionsManagerConfigured() {
        return permissionsManagerConfigured;
    }

    public boolean isPlaceholdersAPIConfigured() {
        return placeholdersapiConfigured;
    }

    public SessionManager getSessionManager() {
        return sessionManager;
    }

    private boolean checkPermissionsPlugin() {
        configuredPlugin = config.getString("permissions-manager-plugin", "luckperms").toLowerCase();

        if ("luckperms".equals(configuredPlugin)) {
            Plugin luckPerms = Bukkit.getPluginManager().getPlugin("LuckPerms");
            if (luckPerms != null && luckPerms.isEnabled()) {
                try {
                    LuckPermsManager.getInstance(this);
                    Utils.consoleLog("LuckPerms detected! Launching related functions");
                    return true;
                } catch (Exception e) {
                    getLogger().severe("ERROR: Failed to initialize LuckPerms API: " + e.getMessage());
                    return false;
                }
            } else {
                getLogger().warning("Failed to initialize permissions system: LuckPerms plugin configured but not found!");
                return false;
            }
        }
        return false;
    }
}