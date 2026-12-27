package fr.cerostudio.core.ui;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Places the parts of a layout file. Computed again on each frame, so it always follows the window. */
final class Layout {

    /** What the screen puts in the layout. */
    interface Parts {
        int width(Element part);

        int height(Element part);

        void draw(Element part, int x, int y, int width, int height);

        /** Background of a panel, or separator of a container. */
        void decorate(Element container, int x, int y, int width, int height);
    }

    private static final Set<String> CONTAINERS = new HashSet<>(Arrays.asList("menu", "panel", "row", "column"));

    private final Element root;
    private Parts parts;
    private int windowWidth;
    private String page = "";

    private Layout(Element root) {
        this.root = root;
    }

    static Layout parse(String xml, Set<String> knownParts) throws Exception {
        Element root = Xml.parse(xml);
        if (!root.getTagName().equals("menu")) throw new IllegalArgumentException("<menu> attendu, pas <" + root.getTagName() + ">");
        check(root, knownParts);
        return new Layout(root);
    }

    /** Finds the mistakes when the file is read, not later in the middle of a frame. */
    private static void check(Element element, Set<String> knownParts) {
        String tag = element.getTagName();
        boolean container = CONTAINERS.contains(tag);
        if (!container && !knownParts.contains(tag)) throw new IllegalArgumentException("élément inconnu <" + tag + ">");
        for (String name : new String[]{"width", "height", "max-width", "max-height"}) {
            if (!element.getAttribute(name).matches("(\\d+%?)?")) throw invalid(tag, name, element);
        }
        for (String name : new String[]{"grow", "gap", "show-from", "show-until"}) {
            if (!element.getAttribute(name).matches("\\d*")) throw invalid(tag, name, element);
        }
        if (!element.getAttribute("hide-on").matches("[a-z ]*")) throw invalid(tag, "hide-on", element);
        if (!element.getAttribute("padding").matches("(\\d+( \\d+)?)?")) throw invalid(tag, "padding", element);
        for (Element child : children(element)) {
            if (!container) throw new IllegalArgumentException("<" + tag + "> ne peut rien contenir");
            check(child, knownParts);
        }
    }

    private static IllegalArgumentException invalid(String tag, String name, Element element) {
        return new IllegalArgumentException("<" + tag + "> : " + name + " invalide \"" + element.getAttribute(name) + "\"");
    }

    private static List<Element> children(Element element) {
        List<Element> children = new ArrayList<>();
        for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element) children.add((Element) node);
        }
        return children;
    }

    static int number(Element element, String name, int fallback) {
        String value = element.getAttribute(name);
        return value.isEmpty() ? fallback : Integer.parseInt(value);
    }

    static int padding(Element element, boolean horizontal) {
        String[] values = element.getAttribute("padding").split(" ");
        String value = values[horizontal ? values.length - 1 : 0];
        return value.isEmpty() ? 0 : Integer.parseInt(value);
    }

    private boolean isVisible(Element element) {
        if (Arrays.asList(element.getAttribute("hide-on").split(" ")).contains(page)) return false;
        return windowWidth >= number(element, "show-from", 0) && windowWidth < number(element, "show-until", Integer.MAX_VALUE);
    }

    private List<Element> visibleChildren(Element element) {
        List<Element> children = children(element);
        children.removeIf(child -> !isVisible(child));
        return children;
    }

    /** True if a part with this tag is on the screen, with all its parents. */
    boolean shows(String tag, String page, int windowWidth) {
        this.windowWidth = windowWidth;
        this.page = page;
        return shows(root, tag);
    }

    private boolean shows(Element element, String tag) {
        if (element.getTagName().equals(tag)) return true;
        for (Element child : visibleChildren(element)) if (shows(child, tag)) return true;
        return false;
    }

    void render(Parts parts, String page, int width, int height) {
        this.parts = parts;
        this.page = page;
        this.windowWidth = width;
        for (Element child : visibleChildren(root)) {
            int w = size(child, true, width);
            int h = size(child, false, height);
            place(child, (width - w) / 2, (height - h) / 2, w, h);
        }
    }

    private void place(Element element, int x, int y, int width, int height) {
        boolean container = CONTAINERS.contains(element.getTagName());
        parts.decorate(element, x, y, width, height);
        int left = x + padding(element, true);
        int top = y + padding(element, false);
        int innerWidth = Math.max(0, width - 2 * padding(element, true));
        int innerHeight = Math.max(0, height - 2 * padding(element, false));
        if (!container) {
            parts.draw(element, left, top, innerWidth, innerHeight);
            return;
        }

        boolean row = element.getTagName().equals("row");
        List<Element> children = visibleChildren(element);
        int along = row ? innerWidth : innerHeight;
        int across = row ? innerHeight : innerWidth;
        int gap = number(element, "gap", 0);
        int free = along - gap * Math.max(0, children.size() - 1);
        int shares = 0;
        for (Element child : children) {
            if (grow(child) > 0) shares += grow(child);
            else free -= size(child, row, along);
        }
        int at = row ? left : top;
        for (Element child : children) {
            int length = size(child, row, along);
            if (grow(child) > 0) {
                length = Math.max(0, free) * grow(child) / shares;
                free -= length;
                shares -= grow(child);
            }
            String align = element.getAttribute("align");
            if (align.isEmpty()) align = row ? "center" : "stretch";
            int thickness = align.equals("stretch") ? across : Math.min(across, size(child, !row, across));
            int offset = align.equals("center") ? (across - thickness) / 2 : align.equals("end") ? across - thickness : 0;
            if (row) place(child, at, top + offset, length, thickness);
            else place(child, left + offset, at, thickness, length);
            at += length + gap;
        }
    }

    private static int grow(Element element) {
        return number(element, "grow", element.getTagName().equals("spacer") ? 1 : 0);
    }

    /** Wanted size, in one direction. */
    private int size(Element element, boolean horizontal, int parent) {
        String name = horizontal ? "width" : "height";
        String fixed = element.getAttribute(name);
        int size = fixed.isEmpty() ? natural(element, horizontal, parent) : length(fixed, parent);
        String max = element.getAttribute("max-" + name);
        return max.isEmpty() ? size : Math.min(size, length(max, parent));
    }

    private static int length(String value, int parent) {
        return value.endsWith("%") ? parent * Integer.parseInt(value.substring(0, value.length() - 1)) / 100 : Integer.parseInt(value);
    }

    private int natural(Element element, boolean horizontal, int parent) {
        int padding = 2 * padding(element, horizontal);
        if (!CONTAINERS.contains(element.getTagName())) {
            return padding + (horizontal ? parts.width(element) : parts.height(element));
        }
        List<Element> children = visibleChildren(element);
        boolean along = element.getTagName().equals("row") == horizontal;
        int total = along ? number(element, "gap", 0) * Math.max(0, children.size() - 1) : 0;
        for (Element child : children) {
            int size = size(child, horizontal, parent - padding);
            total = along ? total + size : Math.max(total, size);
        }
        return total + padding;
    }
}
