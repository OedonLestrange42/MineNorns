package dev.minenorns.model;

/** One visible node, stored in preorder. Only walk has a point. Unused numeric arguments are zero. */
public record ScriptNode(String kind, int depth, int value, Point point, String text) {
    public ScriptNode {
        text = text == null ? "" : text;
    }

    public ScriptNode(String kind, int depth, int value, Point point) {
        this(kind, depth, value, point, "");
    }
}
