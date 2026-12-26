package fr.cerostudio.api.input;

/** Keyboard keys, independent of the window library of each Minecraft version. */
public enum Key {

    // GLFW code (1.13 to 26.2), LWJGL 2 code (up to 1.12.2), SDL scancode (from 26.3)
    A(65, 30, 4),
    B(66, 48, 5),
    C(67, 46, 6),
    D(68, 32, 7),
    E(69, 18, 8),
    F(70, 33, 9),
    G(71, 34, 10),
    H(72, 35, 11),
    I(73, 23, 12),
    J(74, 36, 13),
    K(75, 37, 14),
    L(76, 38, 15),
    M(77, 50, 16),
    N(78, 49, 17),
    O(79, 24, 18),
    P(80, 25, 19),
    Q(81, 16, 20),
    R(82, 19, 21),
    S(83, 31, 22),
    T(84, 20, 23),
    U(85, 22, 24),
    V(86, 47, 25),
    W(87, 17, 26),
    X(88, 45, 27),
    Y(89, 21, 28),
    Z(90, 44, 29),
    NUM_0(48, 11, 39),
    NUM_1(49, 2, 30),
    NUM_2(50, 3, 31),
    NUM_3(51, 4, 32),
    NUM_4(52, 5, 33),
    NUM_5(53, 6, 34),
    NUM_6(54, 7, 35),
    NUM_7(55, 8, 36),
    NUM_8(56, 9, 37),
    NUM_9(57, 10, 38),
    F1(290, 59, 58),
    F2(291, 60, 59),
    F3(292, 61, 60),
    F4(293, 62, 61),
    F5(294, 63, 62),
    F6(295, 64, 63),
    F7(296, 65, 64),
    F8(297, 66, 65),
    F9(298, 67, 66),
    F10(299, 68, 67),
    F11(300, 87, 68),
    F12(301, 88, 69),
    NUMPAD_0(320, 82, 98),
    NUMPAD_1(321, 79, 89),
    NUMPAD_2(322, 80, 90),
    NUMPAD_3(323, 81, 91),
    NUMPAD_4(324, 75, 92),
    NUMPAD_5(325, 76, 93),
    NUMPAD_6(326, 77, 94),
    NUMPAD_7(327, 71, 95),
    NUMPAD_8(328, 72, 96),
    NUMPAD_9(329, 73, 97),
    ESCAPE(256, 1, 41),
    ENTER(257, 28, 40),
    TAB(258, 15, 43),
    BACKSPACE(259, 14, 42),
    SPACE(32, 57, 44),
    CAPS_LOCK(280, 58, 57),
    LEFT_SHIFT(340, 42, 225),
    RIGHT_SHIFT(344, 54, 229),
    LEFT_CONTROL(341, 29, 224),
    RIGHT_CONTROL(345, 157, 228),
    LEFT_ALT(342, 56, 226),
    RIGHT_ALT(346, 184, 230),
    INSERT(260, 210, 73),
    DELETE(261, 211, 76),
    HOME(268, 199, 74),
    END(269, 207, 77),
    PAGE_UP(266, 201, 75),
    PAGE_DOWN(267, 209, 78),
    RIGHT(262, 205, 79),
    LEFT(263, 203, 80),
    DOWN(264, 208, 81),
    UP(265, 200, 82),
    MINUS(45, 12, 45),
    EQUALS(61, 13, 46),
    LEFT_BRACKET(91, 26, 47),
    RIGHT_BRACKET(93, 27, 48),
    BACKSLASH(92, 43, 49),
    SEMICOLON(59, 39, 51),
    APOSTROPHE(39, 40, 52),
    GRAVE(96, 41, 53),
    COMMA(44, 51, 54),
    PERIOD(46, 52, 55),
    SLASH(47, 53, 56),
    UNKNOWN(-1, -1, -1);

    private final int glfw;
    private final int lwjgl2;
    private final int sdl;

    Key(int glfw, int lwjgl2, int sdl) {
        this.glfw = glfw;
        this.lwjgl2 = lwjgl2;
        this.sdl = sdl;
    }

    public static Key fromGlfw(int code) {
        for (Key key : values()) if (key.glfw == code) return key;
        return UNKNOWN;
    }

    public static Key fromLwjgl2(int code) {
        for (Key key : values()) if (key.lwjgl2 == code) return key;
        return UNKNOWN;
    }

    public static Key fromSdl(int code) {
        for (Key key : values()) if (key.sdl == code) return key;
        return UNKNOWN;
    }
}
