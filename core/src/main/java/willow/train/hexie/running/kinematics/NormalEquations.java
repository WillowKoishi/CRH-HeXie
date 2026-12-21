package willow.train.hexie.running.kinematics;

import java.util.Arrays;

/**
 * Damped least squares for the multi-anchor vehicle solve. Each column of the Jacobian
 * holds the derivative of all constraints with respect to a single unknown.
 * The lower triangles of JᵀJ and its Cholesky factor are sufficient for every trial.
 */
final class NormalEquations {
    final double[][] columns;
    private final double[][] normal;
    private final double[][] lower;
    private final double[] rhs;
    private final double[] step;

    NormalEquations(int variables, int constraints) {
        columns = new double[variables][constraints];
        normal = new double[variables][];
        lower = new double[variables][];
        for (int i = 0; i < variables; i++) {
            normal[i] = new double[i + 1];
            lower[i] = new double[i + 1];
        }
        rhs = new double[variables];
        step = new double[variables];
    }

    /** Build once per linearization. Changing the damping only requires refactoring the matrix. */
    void assemble(double[] residual) {
        Arrays.fill(rhs, 0);
        for (int i = 0; i < columns.length; i++) {
            double[] a = columns[i];
            for (int row = 0; row < a.length; row++) rhs[i] -= a[row] * residual[row];
            for (int j = 0; j <= i; j++) {
                double[] b = columns[j];
                double value = 0;
                for (int row = 0; row < a.length; row++) value += a[row] * b[row];
                normal[i][j] = value;
            }
        }
    }

    /** The returned buffer belongs to this solve and is overwritten on the next trial. */
    double[] solve(double damping) {
        int n = columns.length;
        for (int i = 0; i < n; i++) {
            for (int j = 0; j <= i; j++) {
                double value = normal[i][j];
                if (i == j) value += damping * (1 + value);
                for (int k = 0; k < j; k++) value -= lower[i][k] * lower[j][k];
                lower[i][j] = i == j ? Math.sqrt(Math.max(1e-20, value)) : value / lower[j][j];
            }
        }
        for (int i = 0; i < n; i++) {
            step[i] = rhs[i];
            for (int j = 0; j < i; j++) step[i] -= lower[i][j] * step[j];
            step[i] /= lower[i][i];
        }
        for (int i = n - 1; i >= 0; i--) {
            for (int j = i + 1; j < n; j++) step[i] -= lower[j][i] * step[j];
            step[i] /= lower[i][i];
        }
        return step;
    }
}
