package fr.cerostudio.core.ui;

import fr.cerostudio.api.CeroApi;
import fr.cerostudio.core.social.Social;
import fr.cerostudio.core.social.Worlds;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static fr.cerostudio.core.ui.Ui.CONTROL_HEIGHT;
import static fr.cerostudio.core.ui.Ui.tr;

/** The friends and one conversation, side by side when there is enough room. */
final class FriendsPanel {

    private static final int ROW_HEIGHT = 46;
    private static final int LIST_WIDTH = 176;
    private static final int BOTH_WIDTH = 460;
    private static final int LINE_HEIGHT = 18;
    private static final int BUBBLE_MARGIN = 11;
    private static final int TIME_HEIGHT = 20;
    private static final int DAY_HEIGHT = 32;
    private static final int MAX_LENGTH = 500;
    private static final String INPUT = "message";
    private static final String MESSAGES = "messages";

    /** A message cut in lines, or a day. */
    private static final class Block {
        Social.Message message;
        String title; // time or day
        final List<String> lines = new ArrayList<>();
        int files; // the first lines are names of files
        int y;
        int width;
        int height;
    }

    private final Map<String, String> drafts = new HashMap<>();
    private String error = "";
    private Social.Conversation shown;
    private int shownWidth;
    private final List<Block> blocks = new ArrayList<>();
    private int contentHeight;
    private boolean atEnd = true;
    private boolean olderAsked;
    private boolean both;

    /** Leaves the conversation when it hides the list. */
    boolean back() {
        if (both || Social.opened() == null) return false;
        close();
        return true;
    }

    void close() {
        Social.close();
        shown = null;
        error = "";
    }

    void render(Ui ui, int x, int y, int width, int height) {
        String hint = !Social.isConnected() ? "social.no-launcher" : !Social.isReachable() ? "social.offline-server"
                : !Social.isLoaded() ? "social.loading" : Social.friends().isEmpty() ? "social.empty" : null;
        if (hint != null) {
            ui.label(tr(hint), x, y, width, CONTROL_HEIGHT, ui.theme().muted);
            return;
        }
        both = width >= BOTH_WIDTH;
        String opened = Social.opened();
        if (both || opened == null) list(ui, x, y, both ? LIST_WIDTH : width, height);
        if (both) {
            ui.canvas().fill(x + LIST_WIDTH + 14, y, 1, height, 0, ui.theme().line);
            x += LIST_WIDTH + 28;
            width -= LIST_WIDTH + 28;
        }
        Social.Friend friend = opened == null ? null : Social.friend(opened);
        if (friend != null) conversation(ui, friend, x, y, width, height);
        else if (both) ui.label(tr("social.choose"), x, y, width, CONTROL_HEIGHT, ui.theme().muted);
    }

    // --- Friends ---

    private void list(Ui ui, int x, int y, int width, int height) {
        List<Social.Friend> friends = Social.friends();
        int step = ROW_HEIGHT + 4;
        int up = ui.scrollArea("friends", x, y, width, height, friends.size() * step - 4);
        String clicked = null;
        for (int i = 0; i < friends.size(); i++) {
            int top = y + i * step - up;
            if (top + ROW_HEIGHT < y || top > y + height) continue;
            if (row(ui, friends.get(i), x, top, width)) clicked = friends.get(i).uuid;
        }
        ui.unclip();
        if (clicked == null) return;
        if (!clicked.equals(Social.opened())) error = "";
        Social.open(clicked);
        ui.focus(INPUT);
    }

    private boolean row(Ui ui, Social.Friend friend, int x, int y, int width) {
        Theme theme = ui.theme();
        String id = "friend:" + friend.uuid;
        ui.zone(id, x, y, width, ROW_HEIGHT);
        boolean selected = friend.uuid.equals(Social.opened());
        float hover = ui.animate("hover " + id, selected || ui.hover(x, y, width, ROW_HEIGHT));
        ui.canvas().fill(x, y, width, ROW_HEIGHT, theme.controlRadius, Theme.mix(theme.raised & 0xFFFFFF, theme.raised, hover));
        boolean offline = friend.status.equals("offline");
        ui.canvas().fill(x + 12, y + 19, 8, 8, 4, dot(theme, friend));
        int textWidth = width - 32 - (friend.unread > 0 ? 34 : 8);
        ui.label(friend.name, x + 30, y + 6, textWidth, 18, Ui.TEXT_SIZE, friend.unread > 0, offline ? theme.muted : theme.text);
        boolean invites = Worlds.invitation(friend.uuid) != null;
        ui.label(tr(invites ? "world.invites" : "social." + friend.status), x + 30, y + 24, textWidth, 16, 11, false, invites ? theme.text : theme.muted);
        if (friend.unread > 0) {
            String count = friend.unread > 9 ? "9+" : String.valueOf(friend.unread);
            float badge = Math.max(18, ui.canvas().textWidth(count, 11, true) + 10);
            ui.canvas().fill(x + width - 10 - badge, y + 14, badge, 18, 9, theme.accent);
            ui.canvas().text(count, x + width - 10 - (badge + ui.canvas().textWidth(count, 11, true)) / 2, y + 16, 11, true, Theme.on(theme.accent));
        }
        return ui.click(x, y, width, ROW_HEIGHT);
    }

    private static int dot(Theme theme, Social.Friend friend) {
        return friend.status.equals("ingame") ? theme.accent : friend.status.equals("online") ? theme.text : theme.line;
    }

    // --- Conversation ---

    private void conversation(Ui ui, Social.Friend friend, int x, int y, int width, int height) {
        Theme theme = ui.theme();
        int left = x;
        if (!both) {
            if (ui.iconButton("back", "back", x, y, 28, false, theme.text)) {
                close();
                return;
            }
            left += 38;
        }
        ui.canvas().fill(left, y + 10, 8, 8, 4, dot(theme, friend));
        int button = world(ui, friend, x + width, y);
        ui.label(friend.name, left + 18, y, width - (left - x) - 26 - button, 28, 15, true, theme.text);

        Social.Failure failure = Social.takeFailure();
        if (failure != null) {
            error = failure.error;
            // Nothing is lost, unless something else is already written.
            if (drafts.getOrDefault(friend.uuid, "").isEmpty()) drafts.put(friend.uuid, failure.text);
        }
        int bottom = y + height - CONTROL_HEIGHT;
        int end = bottom - 12;
        String error = this.error.isEmpty() ? Worlds.error(friend.uuid) : this.error;
        if (!error.isEmpty()) {
            ui.label(error, x, bottom - 24, width, 18, 12, false, theme.danger);
            end -= 20;
        }
        messages(ui, Social.conversation(), x, y + 40, width - 8, end - y - 40);
        input(ui, friend, x, bottom, width);
    }

    /** Joins the world of this friend, or invites them. Returns the width of the button. */
    private int world(Ui ui, Social.Friend friend, int right, int y) {
        Worlds.Invitation invitation = Worlds.invitation(friend.uuid);
        String label;
        if (invitation != null) label = tr("world.join");
        else if (!Worlds.canInvite() || friend.status.equals("offline")) return 0;
        else label = tr(Worlds.state(friend.uuid) == Worlds.State.INVITED ? "world.invited" : "world.invite");
        int width = ui.buttonWidth(label);
        if (!ui.button("world", label, right - width, y - 2, width, 32, invitation != null ? Ui.Style.PRIMARY : Ui.Style.OUTLINED)) return width;
        error = "";
        if (invitation == null) Worlds.invite(friend.uuid);
        else if (!Worlds.isSameVersion(invitation)) error = tr("world.version").replace("{version}", invitation.version);
        else if (!Worlds.canJoin()) error = tr("world.leave-first");
        else Worlds.join(friend.uuid);
        return width;
    }

    private void input(Ui ui, Social.Friend friend, int x, int y, int width) {
        String before = drafts.getOrDefault(friend.uuid, "");
        boolean send = ui.submitted(INPUT);
        String text = ui.field(INPUT, before, tr("social.write"), x, y, width - CONTROL_HEIGHT - 8, MAX_LENGTH);
        if (!text.equals(before)) error = "";
        boolean ready = !text.trim().isEmpty() && !Social.isSending();
        if (ui.iconButton("send", "send", x + width - CONTROL_HEIGHT, y, CONTROL_HEIGHT, false, ready ? ui.theme().text : ui.theme().muted)) {
            send = true;
            ui.focus(INPUT);
        }
        if (send && ready) {
            Social.send(text.trim());
            text = "";
            error = "";
            atEnd = true;
        }
        drafts.put(friend.uuid, text);
    }

    private void messages(Ui ui, Social.Conversation conversation, int x, int y, int width, int height) {
        Theme theme = ui.theme();
        if (conversation == null || conversation.messages.isEmpty()) {
            boolean empty = conversation != null && conversation.loaded;
            if (empty || error.isEmpty()) ui.label(tr(empty ? "social.no-message" : "social.loading"), x, y, width, CONTROL_HEIGHT, theme.muted);
            shown = conversation;
            return;
        }
        if (conversation != shown || width != shownWidth) update(ui, conversation, width);
        int up = ui.scrollArea(MESSAGES, x, y, width, height, contentHeight);
        float target = ui.scrolled(MESSAGES);
        atEnd = target >= contentHeight - height - 4;
        if (target > 0) olderAsked = false;
        else if (contentHeight > height && conversation.loaded && !conversation.complete && !olderAsked) {
            olderAsked = true;
            Social.loadOlder();
        }
        int top = y - up + Math.max(0, height - contentHeight); // the last message stays next to the field
        for (Block block : blocks) {
            int blockY = top + block.y;
            if (blockY + block.height > y && blockY < y + height) block(ui, block, x, blockY, width);
        }
        ui.unclip();
    }

    private void block(Ui ui, Block block, int x, int y, int width) {
        Theme theme = ui.theme();
        Canvas canvas = ui.canvas();
        float titleWidth = canvas.textWidth(block.title, 11, false);
        if (block.message == null) {
            canvas.text(block.title, x + (width - titleWidth) / 2, y + 9, 11, false, theme.muted);
            return;
        }
        boolean mine = block.message.mine;
        int left = mine ? x + width - block.width : x;
        int bubbleHeight = block.height - TIME_HEIGHT;
        ui.zone("message:" + block.message.id, left, y, block.width, bubbleHeight);
        canvas.fill(left, y, block.width, bubbleHeight, theme.controlRadius, mine ? theme.raised : theme.card);
        if (!mine) canvas.outline(left, y, block.width, bubbleHeight, theme.controlRadius, 1, theme.line);
        for (int i = 0; i < block.lines.size(); i++) {
            canvas.text(block.lines.get(i), left + BUBBLE_MARGIN, y + 8 + i * LINE_HEIGHT, Ui.TEXT_SIZE, false, i < block.files ? theme.muted : theme.text);
        }
        canvas.text(block.title, mine ? x + width - titleWidth : x, y + bubbleHeight + 2, 11, false, theme.muted);
    }

    /** Places the messages again, without moving what the player reads. */
    private void update(Ui ui, Social.Conversation conversation, int width) {
        boolean same = shown != null && shown.uuid.equals(conversation.uuid) && !shown.messages.isEmpty();
        boolean older = same && conversation.messages.get(0).id < shown.messages.get(0).id;
        int before = contentHeight;
        place(ui, conversation, width);
        if (!same || atEnd) ui.scrollToEnd(MESSAGES);
        else if (older) ui.scrollBy(MESSAGES, contentHeight - before);
        if (!same) olderAsked = false;
        shown = conversation;
        shownWidth = width;
    }

    private void place(Ui ui, Social.Conversation conversation, int width) {
        Locale locale = new Locale(CeroApi.launcherSettings().language());
        DateFormat days = DateFormat.getDateInstance(DateFormat.LONG, locale);
        DateFormat times = DateFormat.getTimeInstance(DateFormat.SHORT, locale);
        int maxWidth = Math.max(80, width * 4 / 5) - 2 * BUBBLE_MARGIN;
        blocks.clear();
        contentHeight = 0;
        String lastDay = days.format(new Date());
        for (Social.Message message : conversation.messages) {
            Date date = new Date(message.sent);
            String day = days.format(date);
            if (blocks.isEmpty() || !day.equals(lastDay)) {
                Block title = new Block();
                title.title = lastDay = day;
                add(title, DAY_HEIGHT);
            }
            Block block = new Block();
            block.message = message;
            block.title = times.format(date) + (message.edited ? " · " + tr("social.edited") : "");
            for (String file : message.files) block.lines.add(ui.fit(file, maxWidth, Ui.TEXT_SIZE, false));
            block.files = block.lines.size();
            if (!message.text.isEmpty()) block.lines.addAll(ui.wrap(message.text, maxWidth));
            for (String line : block.lines) block.width = Math.max(block.width, ui.textWidth(line));
            block.width += 2 * BUBBLE_MARGIN;
            add(block, block.lines.size() * LINE_HEIGHT + 16 + TIME_HEIGHT);
        }
    }

    private void add(Block block, int height) {
        block.y = contentHeight;
        block.height = height;
        contentHeight += height + 4;
        blocks.add(block);
    }
}
