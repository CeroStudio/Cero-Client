import fr.cerostudio.api.CeroApi;
import fr.cerostudio.api.event.client.RenderHudEvent;
import fr.cerostudio.api.module.Module;

import java.util.ArrayList;
import java.util.List;

/** Uses the in-game menu like a player: mouse, keyboard and text. */
final class MenuCheck {

    /** Input and pictures, given by the probe. */
    interface Hands {
        void move(int x, int y) throws Exception;
        void press(boolean down) throws Exception;
        void scroll(int notches) throws Exception;
        void type(String text) throws Exception;
        void key(int[] codes) throws Exception;
        void screenshot(String name);
        /** Center of a control of the interface, or null. */
        int[] find(String id) throws Exception;
        String screen();
        /** As if the launcher had sent it. */
        void launcher(String json) throws Exception;
        /** The game gave its key to the launcher. */
        boolean linked() throws Exception;
        /** Null before 26.1, where the characters always arrive. */
        Boolean canWrite();
    }

    static final int[] ESCAPE = {1, 256, 41};
    static final int[] BACKSPACE = {14, 259, 42};
    static final int[] LEFT = {203, 263, 80};
    static final int[] KEY_K = {37, 75, 14};
    static final int[] MENU = {54, 344, 229};
    private static final String BRUNO = "11111111-1111-4111-1111-111111111111";
    private static final String OURS = "GeneratedScreen";

    private final Hands hands;
    final List<String> problems = new ArrayList<>();
    private int screenWidth, step;

    MenuCheck(Hands hands) {
        this.hands = hands;
        CeroApi.events().register(RenderHudEvent.class, e -> screenWidth = e.getDraw().screenWidth());
    }

    private void expect(boolean ok, String problem) {
        if (!ok) problems.add("menu : " + problem);
    }

    private boolean isEnabled(String module) {
        return CeroApi.modules().get(module).isEnabled();
    }

    /** The mouse goes to a control on one call, and clicks on the next one. */
    private void point(String id) throws Exception {
        int[] center = hands.find(id);
        if (center == null) problems.add("menu: " + id + " not found, step " + (step - 1));
        else hands.move(center[0], center[1]);
    }

    private String fps(String setting) {
        return ModuleCheck.setting("fps", setting).save();
    }

    /** One action per call, a few ticks apart. Returns true at the end. */
    boolean next() throws Exception {
        switch (step++) {
            case 0: hands.key(MENU); break;
            case 1:
                expect(hands.screen().equals(OURS), "not opened by right Shift, screen " + hands.screen());
                expect(!Boolean.TRUE.equals(hands.canWrite()), "text input active without a chosen field");
                point("search");
                break;
            case 2: hands.screenshot("menu"); break;
            case 3: click(); break;
            case 4:
                expect(!Boolean.FALSE.equals(hands.canWrite()), "text input inactive in the search");
                hands.type("zoo");
                break;
            case 5:
                expect(hands.find("module:fps") == null, "the search does not filter");
                point("module:zoom");
                break;
            case 6: click(); break;
            case 7:
                expect(!isEnabled("zoom") && isEnabled("fps"), "the card does not turn the module off");
                click();
                break;
            case 8:
                expect(isEnabled("zoom"), "the card does not turn the module on again");
                point("search");
                break;
            case 9: click(); break;
            case 10: for (int i = 0; i < 3; i++) hands.key(BACKSPACE); break;
            case 11: point("settings:fps"); break;
            case 12: click(); break;
            case 13: point("setting:key"); break;
            case 14: click(); break;
            case 15: hands.key(KEY_K); break;
            case 16:
                expect(fps("key").equals("k"), "shortcut " + fps("key"));
                click();
                break;
            case 17: hands.key(ESCAPE); break; // removes it
            case 18:
                expect(fps("key").equals("none"), "Escape does not remove the shortcut");
                expect(isEnabled("fps"), "the shortcut acts while it is being typed");
                hands.scroll(-3);
                break;
            case 19: point("setting:text-color"); break;
            case 20: click(); break;
            case 21: hands.screenshot("color"); break;
            case 22: point("palette:3"); break;
            case 23: click(); break;
            case 24:
                expect(fps("text-color").equals("#FFF87171"), "couleur " + fps("text-color"));
                ModuleCheck.setting("fps", "text-color").load("#FF5555");
                hands.key(ESCAPE); // back to the settings
                break;
            case 25: point("page:themes"); break;
            case 26: click(); break;
            case 27: hands.screenshot("themes"); break;
            case 28: point("theme:braise"); break;
            case 29: click(); break;
            case 30: point("page:all"); break;
            case 31: click(); break;
            case 32: hands.screenshot("braise"); break;
            case 33: point("page:themes"); break;
            case 34: click(); break;
            case 35: point("theme:cero"); break;
            case 36: click(); break;
            case 37: point("page:all"); break;
            case 38: click(); break;
            case 39: point("new-profile"); break;
            case 40: click(); break;
            case 41: hands.type("pv p"); break; // the space is not allowed
            case 42: point("create-profile"); break;
            case 43: click(); break;
            case 44:
                expect(CeroApi.modules().profile().equals("pvp"), "profile not created, " + CeroApi.modules().profile());
                expect(fps("scale").equals("1.5"), "the new profile does not copy the settings");
                point("profile:" + ModuleCheck.PROFILE);
                break;
            case 45: click(); break;
            case 46:
                expect(CeroApi.modules().profile().equals(ModuleCheck.PROFILE), "profil " + CeroApi.modules().profile());
                point("profile:pvp");
                break;
            case 47: point("delete:pvp"); break;
            case 48: click(); break;
            case 49:
                expect(CeroApi.modules().profiles().contains("pvp"), "profile deleted without confirmation");
                click();
                break;
            case 50:
                expect(!CeroApi.modules().profiles().contains("pvp"), "profile not deleted");
                point("edit-hud");
                break;
            case 51: click(); break;
            case 52: point("hud:fps"); break;
            case 53: hands.press(true); break;
            case 54: hands.press(false); break;
            case 55: hands.screenshot("editor"); break;
            case 56: point("hud-remove"); break;
            case 57: click(); break;
            case 58:
                expect(!isEnabled("fps"), "the editor does not remove the module");
                point("hud-add");
                break;
            case 59: click(); break;
            case 60: point("add:fps"); break;
            case 61: click(); break;
            case 62:
                expect(isEnabled("fps"), "the editor does not put the module back");
                hands.key(ESCAPE); // closes its settings
                break;
            case 63: point("hud:fps"); break;
            case 64: hands.press(true); break;
            case 65: hands.move(screenWidth / 2, 40); break;
            case 66: hands.screenshot("move"); break;
            case 67: hands.press(false); break;
            case 68:
                expect(fps("corner").equals("top_center"), "fps en " + fps("corner"));
                expect(!fps("y").equals("4"), "the editor does not move the module");
                hands.key(ESCAPE); // closes its settings
                break;
            case 69: hands.key(ESCAPE); break; // back to the menu
            case 70:
                expect(hands.screen().equals(OURS), "the editor does not go back to the menu");
                expect(hands.linked(), "the game does not have the key of the launcher");
                friends(1);
                point("page:friends");
                break;
            case 71: click(); break;
            case 72: point("friend:" + BRUNO); break;
            case 73: click(); break;
            case 74:
                expect(!Boolean.FALSE.equals(hands.canWrite()), "text input inactive in the conversation");
                friends(0);
                conversation("");
                hands.type("Slut Bruno");
                for (int i = 0; i < 9; i++) hands.key(LEFT);
                hands.type("a");
                break;
            case 75: hands.screenshot("friends"); break;
            case 76: point("send"); break;
            case 77: click(); break;
            case 78:
                conversation("," + message(3, true, "Salut Bruno"));
                break;
            case 79:
                expect(hands.find("message:3") != null, "the sent message is not shown");
                hands.key(ESCAPE);
                break;
            case 80:
                hands.launcher("{\"type\":\"message\",\"uuid\":\"" + BRUNO + "\",\"name\":\"Bruno\",\"text\":\"Tu viens ?\"}");
                break;
            case 81: hands.screenshot("notice"); break;
            case 82: hands.key(MENU); break;
            case 83: point("page:skins"); break;
            case 84: click(); break;
            case 85: wardrobe(); break;
            case 86: point("skin-1"); break;
            case 87: click(); break;
            case 88:
                expect(hands.find("wear") != null, "a skin cannot be worn");
                hands.screenshot("skins");
                break;
            case 89: point("skins:capes"); break;
            case 90: click(); break;
            case 91: expect(hands.find("cape-ceroclient") != null, "the capes are not shown"); break;
            case 92: hands.screenshot("capes"); break;
            case 93: hands.key(ESCAPE); break;
            case 94: break;
            default:
                expect(hands.screen().equals("none"), "Escape leaves the screen " + hands.screen());
                for (Module module : CeroApi.modules().all()) expect(module.isEnabled(), module.id() + " off at the end");
                return true;
        }
        return false;
    }

    private void wardrobe() throws Exception {
        java.awt.image.BufferedImage skin = new java.awt.image.BufferedImage(64, 64, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for (int i = 0; i < 64 * 64; i++) skin.setRGB(i % 64, i / 64, i / 64 < 16 ? 0xFFD8A078 : i / 64 < 32 ? 0xFF3A7ACF : 0xFFC05A4A);
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(skin, "png", png);
        String data = java.util.Base64.getEncoder().encodeToString(png.toByteArray());
        for (String id : new String[]{"player", "skin-1"}) hands.launcher("{\"type\":\"picture\",\"id\":\"" + id + "\",\"data\":\"" + data + "\"}");
        hands.launcher("{\"type\":\"wardrobe\",\"loaded\":true,\"previous_loaded\":false,\"busy\":false,\"error\":\"\",\"previous\":[],"
                + "\"skins\":[{\"id\":\"1\",\"name\":\"Blue\",\"slim\":false,\"worn\":false}],"
                + "\"capes\":[{\"id\":\"ceroclient\",\"name\":\"CeroClient\",\"slim\":false,\"worn\":true}]}");
    }

    private void friends(int unread) throws Exception {
        hands.launcher("{\"type\":\"friends\",\"reachable\":true,\"loaded\":true,\"friends\":["
                + "{\"uuid\":\"" + BRUNO + "\",\"name\":\"Bruno\",\"status\":\"ingame\",\"unread\":" + unread + "},"
                + "{\"uuid\":\"c\",\"name\":\"Chloe\",\"status\":\"offline\",\"unread\":0}]}");
    }

    private static String message(int id, boolean mine, String text) {
        return "{\"id\":" + id + ",\"sent\":" + (System.currentTimeMillis() - 60000 * (10 - id)) + ",\"mine\":" + mine
                + ",\"edited\":false,\"text\":\"" + text + "\",\"files\":[]}";
    }

    private void conversation(String more) throws Exception {
        hands.launcher("{\"type\":\"conversation\",\"uuid\":\"" + BRUNO + "\",\"loaded\":true,\"complete\":true,\"sending\":false,\"messages\":["
                + message(1, false, "Hi, are you playing?") + "," + message(2, false, "We are on the usual server") + more + "]}");
    }

    private void click() throws Exception {
        hands.press(true);
        hands.press(false);
    }
}
