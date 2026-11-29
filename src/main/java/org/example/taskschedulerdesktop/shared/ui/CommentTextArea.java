package org.example.taskschedulerdesktop.shared.ui;

import javafx.geometry.Orientation;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.layout.Region;

/** Поле комментария растёт с учётом автоматических и явных переносов строк. */
public final class CommentTextArea extends TextArea {
    private static final int BUTTON_HEIGHT = 32;
    private static final int MAX_HEIGHT = 132;

    public CommentTextArea() {
        setWrapText(true);
        setMinHeight(USE_PREF_SIZE);
        setMaxHeight(USE_PREF_SIZE);
        textProperty().addListener(observable -> requestLayout());
        fontProperty().addListener(observable -> requestLayout());
    }

    @Override
    public Orientation getContentBias() {
        return Orientation.HORIZONTAL;
    }

    @Override
    protected double computePrefHeight(double width) {
        if (getLength() == 0 || width <= 0 || !(lookup(".scroll-pane") instanceof ScrollPane scroll)
                || !(scroll.getContent() instanceof Region content)) {
            return BUTTON_HEIGHT;
        }
        // Измеряем ту же область, которая отображает текст: переносы и метрики шрифта совпадают.
        double innerWidth = width - scroll.getInsets().getLeft() - scroll.getInsets().getRight();
        double height = content.prefHeight(Math.max(1, innerWidth))
                + scroll.getInsets().getTop() + scroll.getInsets().getBottom();
        return Math.clamp(Math.ceil(height), BUTTON_HEIGHT, MAX_HEIGHT);
    }
}
