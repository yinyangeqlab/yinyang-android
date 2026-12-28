package com.yinyangeq.qudelixprobe;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.stream.Collectors;

/** Each entry is one committed editor action, including an import or a reset. */
final class EqEditHistory {
    private static final int LIMIT = 40;

    /** What a draft is besides its filters. A step carries it when a whole draft was replaced. */
    static final class Source {
        final String name, document, pair, pairTitle;
        final boolean renamed;
        final Peq reload;
        Source(String name, String document, boolean renamed, String pair, String pairTitle, Peq reload) {
            this.name = name;
            this.document = document;
            this.renamed = renamed;
            this.pair = pair;
            this.pairTitle = pairTitle;
            this.reload = reload;
        }
        Source swapChannels() {
            return new Source(name, document, renamed, pair, pairTitle,
                    reload != null && reload.parametric() ? reload.swapChannels() : reload);
        }
    }
    /** load is shared by the steps of both stages that one action replaced together. */
    static final class Step {
        final Peq eq;
        final Source source;
        final String load;
        private Step(Peq eq, Source source, String load) {
            this.eq = eq;
            this.source = source;
            this.load = load;
        }
    }

    private final ArrayDeque<Step> undo = new ArrayDeque<>();
    private final ArrayDeque<Step> redo = new ArrayDeque<>();

    boolean canUndo() { return !undo.isEmpty(); }
    boolean canRedo() { return !redo.isEmpty(); }
    Peq first() { return undo.isEmpty() ? null : undo.peekFirst().eq; }

    void record(Peq before, Peq after) {
        if (after != null && before.same(after)) return;
        push(new Step(before.copy(), null, null));
    }
    /** A replaced draft is always one step, even with equal filters, because its name and file changed. */
    void replaced(Peq before, Source source, String load) {
        push(new Step(before.copy(), source, load));
    }
    private void push(Step step) {
        if (undo.size() == LIMIT) undo.removeFirst();
        undo.addLast(step);
        redo.clear();
    }

    Peq undo(Peq current) { return move(true, current, null).eq; }
    Peq redo(Peq current) { return move(false, current, null).eq; }

    /** The step to show next. Its source is null when the draft keeps its name and file. */
    Step move(boolean back, Peq current, Source now) {
        ArrayDeque<Step> from = back ? undo : redo, to = back ? redo : undo;
        if (from.isEmpty()) return new Step(current, null, null);
        Step step = from.removeLast();
        to.addLast(new Step(current.copy(), step.source == null ? null : now, step.load));
        return step;
    }

    /** The load that the next step would take back, or null for an ordinary edit. */
    String nextLoad(boolean back) {
        Step next = (back ? undo : redo).peekLast();
        return next == null ? null : next.load;
    }
    /** One action replaced both stages, and neither was edited since, so both go back together. */
    boolean movesWith(EqEditHistory other, boolean back) {
        String load = nextLoad(back);
        return load != null && load.equals(other.nextLoad(back));
    }
    /** The other stage still holds its half of this load below later edits. */
    boolean holds(String load, boolean back) {
        for (Step step : back ? undo : redo) if (load != null && load.equals(step.load)) return true;
        return false;
    }

    void clear() { undo.clear(); redo.clear(); }

    /** Left and right follow the listener's ears when the DAC outputs are exchanged. */
    void swapChannels() {
        for (ArrayDeque<Step> steps : java.util.Arrays.asList(undo, redo))
            for (int i = steps.size(); i > 0; i--) {
                Step step = steps.removeFirst();
                steps.addLast(new Step(step.eq.parametric() ? step.eq.swapChannels() : step.eq,
                        step.source == null ? null : step.source.swapChannels(), step.load));
            }
    }

    /** The listener changed this draft after it was loaded. A draft that was only opened can be replaced. */
    static boolean edited(boolean staged, Peq draft, Peq loaded) {
        return staged && draft != null && !draft.same(loaded);
    }

    /** Undo steps for a draft that is replaced as a whole, so one Undo brings the earlier draft back. */
    static String replacing(int group, String undoBlocks, Peq before, Source source, String load) {
        EqEditHistory steps = new EqEditHistory();
        steps.reload(group, undoBlocks, "");
        if (before != null) steps.replaced(before, source, load);
        return steps.undoBlocks();
    }

    String undoBlocks() { return encode(undo); }
    String redoBlocks() { return encode(redo); }

    void reload(int group, String undoBlocks, String redoBlocks) {
        clear();
        try {
            decode(undo, undoBlocks, group);
            decode(redo, redoBlocks, group);
        } catch (IllegalArgumentException invalid) {
            clear();
        }
    }

    // An ordinary step is one block, as in earlier versions. A replaced draft adds seven more fields.
    private static String encode(ArrayDeque<Step> values) {
        return values.stream().map(step -> {
            String eq = Base64.getEncoder().encodeToString(step.eq.bytes);
            Source s = step.source;
            if (s == null) return eq;
            return String.join(":", eq, pack(step.load), pack(s.name), pack(s.document), s.renamed ? "1" : "0",
                    pack(s.pair), pack(s.pairTitle),
                    s.reload == null ? "-" : Base64.getEncoder().encodeToString(s.reload.bytes));
        }).collect(Collectors.joining(","));
    }
    private static String pack(String value) {
        return value == null ? "-" : Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
    private static String unpack(String value) {
        return value.equals("-") ? null : new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
    }
    private static Peq block(String value, int group) {
        return new Peq(group, Base64.getDecoder().decode(value));
    }
    private static void decode(ArrayDeque<Step> list, String data, int group) {
        if (data.isEmpty()) return;
        for (String block : data.split(",", LIMIT)) {
            String[] part = block.split(":", -1);
            if (part.length != 1 && part.length != 8) throw new IllegalArgumentException("Unreadable editor step.");
            list.addLast(part.length == 1 ? new Step(block(block, group), null, null)
                    : new Step(block(part[0], group), new Source(unpack(part[2]), unpack(part[3]), part[4].equals("1"),
                            unpack(part[5]), unpack(part[6]), part[7].equals("-") ? null : block(part[7], group)), unpack(part[1])));
        }
    }
}
