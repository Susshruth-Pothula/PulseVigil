package io.github.susshruthpothula.pulsevigil.check;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The regions every check runs from. The scheduler queues each due check once per region,
 * and each checker agent only takes the checks for its own region.
 */
@Component
public class CheckRegions {

    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,31}");

    private final List<String> all;

    public CheckRegions(@Value("${pulsevigil.regions}") List<String> regions) {
        Set<String> names = new LinkedHashSet<>();
        for (String region : regions) {
            if (!names.add(validName(region))) {
                throw new IllegalStateException("Region '" + region.strip() + "' is listed twice");
            }
        }
        if (names.isEmpty()) {
            throw new IllegalStateException("pulsevigil.regions needs at least one region");
        }
        this.all = List.copyOf(names);
    }

    public List<String> all() {
        return all;
    }

    /** Region names end up in Redis keys and in the database, so keep them short and plain. */
    static String validName(String region) {
        String name = region == null ? "" : region.strip();
        if (!NAME.matcher(name).matches()) {
            throw new IllegalStateException("Region '" + name
                    + "' must be 1-32 lowercase letters, digits or dashes, e.g. eu-central");
        }
        return name;
    }
}
