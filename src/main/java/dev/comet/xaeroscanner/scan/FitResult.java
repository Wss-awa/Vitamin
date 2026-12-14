package dev.comet.xaeroscanner.scan;

/**
 * 归一化直线 a*x + b*z + c = 0（a²+b² = 1）。
 * 对应 SLM 里 XaeroMapScanner.GoalLiquidImpl.FitResult。
 */
public record FitResult(double a, double b, double c) {

    public double signedDistance(double x, double z) {
        return a * x + b * z + c;
    }

    public FitResult shift(double delta) {
        return new FitResult(a, b, c + delta);
    }

    /** 过两点构造直线；两点重合时返回 null。 */
    public static FitResult through(double x1, double z1, double x2, double z2) {
        double a = z1 - z2;
        double b = x2 - x1;
        double c = -(a * x1 + b * z1);
        double len = Math.sqrt(a * a + b * b);
        if (len < 1.0E-9) return null;
        return new FitResult(a / len, b / len, c / len);
    }
}
