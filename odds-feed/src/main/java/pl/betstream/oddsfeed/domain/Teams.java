package pl.betstream.oddsfeed.domain;

import java.util.List;
import java.util.random.RandomGenerator;

/** Sample team names for simulated matches. */
public final class Teams {

    static final List<String> NAMES = List.of(
            "Northfield Rovers", "Eastport United", "Westbrook Athletic", "Southgate City",
            "Riverside Wanderers", "Hillcrest Albion", "Lakeside Town", "Oakridge Rangers",
            "Stonebridge FC", "Ashford Harriers", "Kingsbury Celtic", "Millbrook Dynamo");

    private Teams() {
    }

    /** Two different random team names: home first, away second. */
    public static List<String> pickPair(RandomGenerator random) {
        int home = random.nextInt(NAMES.size());
        int away = random.nextInt(NAMES.size() - 1);
        if (away >= home) {
            away++;
        }
        return List.of(NAMES.get(home), NAMES.get(away));
    }
}
