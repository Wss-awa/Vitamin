package dev.comet.xaeroscanner.modules.searcharea;

public enum SearchAreaModes {
    Rectangle,
    Spiral;

    @Override
    public String toString() {
        return this == Rectangle ? "矩形" : "螺旋";
    }
}
