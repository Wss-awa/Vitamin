package dev.comet.xaeroscanner.scan;

import java.util.ArrayList;
import java.util.List;

/**
 * 把「红点（新区块）」和「蓝点（熔岩柱区块−新区块）」用一条直线分开。
 * 直线取法：穷举任意两点连线 → 上下平移取最优 → 按「分对的数量」打分，并列时取离玩家近的。
 *
 * 逐行对应 SLM 的 XaeroMapScanner.GoalLiquidImpl#findBestLine / evaluateCandidateLine / scoreLine / betterFit。
 */
public final class LineFitter {

    private static final double EPS = 1.0E-9;

    /** 暴力枚举是 O(n³)；高亮点数过多时先等距抽样，避免卡死主线程。 */
    private static final int MAX_POINTS = 256;

    private LineFitter() {
    }

    public static FitResult best(List<double[]> red, List<double[]> blue, double playerX, double playerZ) {
        List<double[]> all = new ArrayList<>(red.size() + blue.size());
        all.addAll(red);
        all.addAll(blue);

        if (all.size() > MAX_POINTS) all = subsample(all, MAX_POINTS);
        if (all.size() < 2) return null;

        FitResult best = null;
        int bestScore = 0;

        for (int i = 0; i < all.size(); i++) {
            double[] p1 = all.get(i);
            for (int j = i + 1; j < all.size(); j++) {
                double[] p2 = all.get(j);
                FitResult base = FitResult.through(p1[0], p1[1], p2[0], p2[1]);
                if (base == null) continue;

                Candidate candidate = evaluate(base, red, blue, playerX, playerZ);
                if (candidate == null) continue;

                if (best == null || candidate.score() > bestScore) {
                    best = candidate.line();
                    bestScore = candidate.score();
                }
            }
        }

        return best;
    }

    private static Candidate evaluate(FitResult base, List<double[]> red, List<double[]> blue,
                                      double playerX, double playerZ) {
        List<double[]> all = new ArrayList<>(red.size() + blue.size());
        all.addAll(red);
        all.addAll(blue);

        double minAbs = Double.POSITIVE_INFINITY;
        for (double[] p : all) {
            double d = Math.abs(base.signedDistance(p[0], p[1]));
            if (d > EPS) minAbs = Math.min(minAbs, d);
        }

        if (!Double.isFinite(minAbs)) {
            FitResult plus = base.shift(EPS);
            FitResult minus = base.shift(-EPS);
            return better(plus, score(plus, red, blue), minus, score(minus, red, blue), playerX, playerZ);
        }

        double delta = minAbs * 0.5;
        FitResult plus = base.shift(delta);
        FitResult minus = base.shift(-delta);
        return better(plus, score(plus, red, blue), minus, score(minus, red, blue), playerX, playerZ);
    }

    /** 红点在直线正侧、蓝点在负侧才算分。 */
    private static int score(FitResult line, List<double[]> red, List<double[]> blue) {
        int score = 0;
        for (double[] p : red) {
            if (line.signedDistance(p[0], p[1]) > EPS) score++;
        }
        for (double[] p : blue) {
            if (line.signedDistance(p[0], p[1]) < -EPS) score++;
        }
        return score;
    }

    private static Candidate better(FitResult l1, int s1, FitResult l2, int s2, double px, double pz) {
        if (s1 > s2) return new Candidate(s1, l1);
        if (s2 > s1) return new Candidate(s2, l2);

        double d1 = Math.abs(l1.signedDistance(px, pz));
        double d2 = Math.abs(l2.signedDistance(px, pz));
        return d1 <= d2 ? new Candidate(s1, l1) : new Candidate(s2, l2);
    }

    private static List<double[]> subsample(List<double[]> all, int limit) {
        List<double[]> out = new ArrayList<>(limit);
        double step = (double) all.size() / limit;
        for (int i = 0; i < limit; i++) out.add(all.get((int) (i * step)));
        return out;
    }

    private record Candidate(int score, FitResult line) {
    }
}
