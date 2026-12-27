package fr.cerostudio.core.ui;

import fr.cerostudio.core.social.Social;

/** Announces the messages of the friends, in the corner of the window. */
public final class Notices {

    private static final int WIDTH = 290;
    private static final int HEIGHT = 58;
    private static final int MARGIN = 16;

    private Notices() {}

    public static boolean isEmpty() {
        return Social.notices().isEmpty();
    }

    public static void render(Ui ui) {
        Theme theme = ui.theme();
        Canvas canvas = ui.canvas();
        int x = ui.width() - WIDTH - MARGIN;
        int y = ui.height() - MARGIN; // the game uses the top for its own messages
        for (Social.Notice notice : Social.notices()) {
            y -= HEIGHT;
            canvas.fill(x, y, WIDTH, HEIGHT, theme.cardRadius, theme.panel | 0xFF000000);
            canvas.outline(x, y, WIDTH, HEIGHT, theme.cardRadius, 1, theme.line);
            canvas.icon(notice.text == null ? "friends" : "messages", notice.text != null, x + 14, y + 17, 24, theme.accent);
            ui.zone("notice", x, y, WIDTH, HEIGHT);
            ui.label(notice.name, x + 50, y + 10, WIDTH - 64, 18, Ui.TEXT_SIZE, true, theme.text);
            ui.label(notice.text == null ? Ui.tr("world.invites") : notice.text.replace('\n', ' '), x + 50, y + 29, WIDTH - 64, 18, 12, false, theme.muted);
            y -= 8;
        }
    }
}
