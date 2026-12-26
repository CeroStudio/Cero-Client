import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.EventPriority;
import fr.cerostudio.api.event.client.FovEvent;
import fr.cerostudio.api.event.client.GammaEvent;
import fr.cerostudio.api.game.GameApi;
import fr.cerostudio.api.game.GameKey;
import fr.cerostudio.api.module.Module;
import fr.cerostudio.api.module.ModuleApi;
import fr.cerostudio.api.module.setting.Setting;

import java.util.ArrayList;
import java.util.List;

/** Checks the modules of CeroClient in the game. */
final class ModuleCheck {

    static final String PROFILE = "test";

    private double gameFov, finalFov, gameGamma = -1, finalGamma = -1;

    ModuleCheck() {
        CeroApi.events().register(FovEvent.class, EventPriority.HIGHEST, e -> gameFov = e.getFov());
        CeroApi.events().register(FovEvent.class, EventPriority.LOWEST, e -> finalFov = e.getFov());
        CeroApi.events().register(GammaEvent.class, EventPriority.HIGHEST, e -> gameGamma = e.getGamma());
        CeroApi.events().register(GammaEvent.class, EventPriority.LOWEST, e -> finalGamma = e.getGamma());
    }

    static Setting<?> setting(String module, String id) {
        for (Setting<?> setting : CeroApi.modules().get(module).settings()) if (setting.id().equals(id)) return setting;
        throw new IllegalArgumentException(module + "." + id);
    }

    /** On a new installation. */
    List<String> defaults() {
        List<String> problems = new ArrayList<>();
        ModuleApi modules = CeroApi.modules();
        if (modules.all().size() != 11) problems.add("modules : " + modules.all().size());
        for (Module module : modules.all()) {
            boolean expected = module.id().equals("fps") || module.id().equals("zoom") || module.id().equals("title-screen");
            if (module.isActive() != expected) problems.add("au départ, " + module.id() + " actif : " + module.isActive());
        }
        if (gameFov < 30 || Math.abs(gameFov - finalFov) > 0.001) problems.add("champ de vision au repos : " + gameFov + " -> " + finalFov);
        if (gameGamma < 0 || gameGamma > 1 || gameGamma != finalGamma) problems.add("luminosité au repos : " + gameGamma + " -> " + finalGamma);
        modules.get("fps").setEnabled(false); // leaves room for the picture of GameCheck
        return problems;
    }

    void enableAll() {
        ModuleApi modules = CeroApi.modules();
        modules.useProfile(PROFILE);
        for (Module module : modules.all()) module.setEnabled(true);
        setting("fps", "scale").load("1.5");
        setting("fps", "text-color").load("#FF5555");
        setting("ping", "y").load("44");
        setting("cps", "y").load("26");
        setting("coordinates", "y").load("62");
        CeroApi.game().setDown(GameKey.FORWARD, true);
    }

    List<String> sprintStarted() {
        List<String> problems = new ArrayList<>();
        if (!CeroApi.game().isDown(GameKey.SPRINT)) problems.add("sprint : s'arrête quand la touche est relâchée");
        return problems;
    }

    List<String> zoomed() {
        List<String> problems = new ArrayList<>();
        GameApi game = CeroApi.game();
        double ratio = Math.tan(Math.toRadians(gameFov / 2)) / Math.tan(Math.toRadians(finalFov / 2));
        if (Math.abs(ratio - 4) > 0.05) problems.add("zoom : x" + ratio);
        if (gameGamma > 1 || finalGamma != 10) problems.add("luminosité : " + gameGamma + " -> " + finalGamma);
        if (game.isDown(GameKey.SPRINT)) problems.add("sprint : ne s'arrête pas au deuxième appui");
        if (!game.keyName(GameKey.FORWARD).equals("W") && !game.keyName(GameKey.FORWARD).equals("Z")) problems.add("nom de touche : " + game.keyName(GameKey.FORWARD));
        for (Module module : CeroApi.modules().all()) if (!module.isActive()) problems.add(module.id() + " inactif");
        return problems;
    }

    List<String> zoomReleased() {
        List<String> problems = new ArrayList<>();
        if (Math.abs(gameFov - finalFov) > 0.001) problems.add("zoom : reste actif, " + gameFov + " -> " + finalFov);
        return problems;
    }

    /** In a second launch, after enableAll() in the first one. */
    static List<String> restarted() {
        List<String> problems = new ArrayList<>();
        ModuleApi modules = CeroApi.modules();
        if (!modules.profile().equals(PROFILE)) problems.add("profil après redémarrage : " + modules.profile());
        for (Module module : modules.all()) if (!module.isActive()) problems.add("éteint après redémarrage : " + module.id());
        if (!setting("fps", "scale").save().equals("1.5")) problems.add("taille après redémarrage : " + setting("fps", "scale").save());
        if (!setting("fps", "text-color").save().equals("#FFFF5555")) problems.add("couleur après redémarrage : " + setting("fps", "text-color").save());
        if (!setting("fps", "corner").save().equals("top_center")) problems.add("position après redémarrage : " + setting("fps", "corner").save());
        return problems;
    }
}
