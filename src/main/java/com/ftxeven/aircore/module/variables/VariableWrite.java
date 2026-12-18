package com.ftxeven.aircore.module.variables;

import org.jetbrains.annotations.Nullable;

public sealed interface VariableWrite
        permits VariableWrite.Add, VariableWrite.Subtract, VariableWrite.Set, VariableWrite.Reset, VariableWrite.Toggle {

    // the write that a hook entry or an action asks for. When more than one is given, add comes first, then subtract,
    // set, reset and toggle. null when none is
    static @Nullable VariableWrite of(@Nullable Double add,
                                      @Nullable Double subtract,
                                      @Nullable String set,
                                      boolean reset,
                                      boolean toggle) {
        if (add != null) {
            return new Add(add);
        }

        if (subtract != null) {
            return new Subtract(subtract);
        }

        if (set != null) {
            return new Set(set);
        }

        if (reset) {
            return new Reset();
        }

        if (toggle) {
            return new Toggle();
        }

        return null;
    }

    record Add(double amount) implements VariableWrite {}

    record Subtract(double amount) implements VariableWrite {}

    record Set(String value) implements VariableWrite {}

    record Reset() implements VariableWrite {}

    record Toggle() implements VariableWrite {}
}