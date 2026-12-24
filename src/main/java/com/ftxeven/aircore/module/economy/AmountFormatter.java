package com.ftxeven.aircore.module.economy;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.message.MiniText;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;

// amounts as text, and back
public final class AmountFormatter {

    private static final DecimalFormatSymbols SYMBOLS = DecimalFormatSymbols.getInstance(Locale.US);
    private static final ThreadLocal<Map<String, DecimalFormat>> PATTERNS = ThreadLocal.withInitial(HashMap::new);

    private final ConfigManager configs;

    AmountFormatter(ConfigManager configs) {
        this.configs = configs;
    }

    // Writing

    // the styled amount
    public String format(double amount) {
        return styled(number(amount, general().numberFormat()));
    }

    // %key%, %key_plain%, %key_number% and %key_raw%
    public void formatInto(Map<String, String> placeholders,
                           String key,
                           double amount) {
        String number = number(amount, general().numberFormat());
        String styled = styled(number);

        put(placeholders, key, styled, MiniText.plain(styled), number,
                number(amount, EconomyConfig.NumberFormat.RAW));
    }

    // the same, with the configured empty text in place of no tax
    public void formatTaxInto(Map<String, String> placeholders,
                              String key,
                              double tax) {
        if (tax > 0) {
            formatInto(placeholders, key, tax);
            return;
        }

        String empty = configs.lang().get("placeholders.empty.tax").getFirst();
        String plain = MiniText.plain(empty);

        put(placeholders, key, empty, plain, plain, plain);
    }

    // Reading

    // amounts above 0 only
    public OptionalDouble parse(String raw) {
        OptionalDouble parsed = parseSigned(raw);

        return parsed.isPresent() && parsed.getAsDouble() > 0 ? parsed : OptionalDouble.empty();
    }

    // zero and negatives too
    public OptionalDouble parseSigned(String raw) {
        EconomyConfig.General general = general();
        String text = raw.trim();
        double multiplier = 1;

        if (general.allowShorthandInput()) {
            List<String> suffixes = general.formatShortSuffix();

            for (int exponent = suffixes.size() - 1; exponent >= 1; exponent--) {
                String suffix = suffixes.get(exponent);
                int cut = text.length() - suffix.length();

                if (!suffix.isEmpty() && cut > 0 && text.regionMatches(true, cut, suffix, 0, suffix.length())) {
                    text = text.substring(0, cut).trim();
                    multiplier = Math.pow(1000, exponent);
                    break;
                }
            }
        }

        double value;

        try {
            value = Double.parseDouble(text) * multiplier;
        } catch (NumberFormatException e) {
            return OptionalDouble.empty();
        }

        if (!Double.isFinite(value)) {
            return OptionalDouble.empty();
        }

        if (!general.allowDecimals() && value != Math.floor(value)) {
            if (general.decimalHandling() == EconomyConfig.DecimalHandling.REJECT) {
                return OptionalDouble.empty();
            }

            value = Math.floor(value);
        }

        return OptionalDouble.of(value);
    }

    // Internals

    private EconomyConfig.General general() {
        return configs.economy().general();
    }

    private String styled(String number) {
        return general().format().replace("%amount%", number);
    }

    private String number(double amount,
                          EconomyConfig.NumberFormat style) {
        boolean decimals = general().allowDecimals();
        String simple = decimals ? "0.##" : "0";

        return switch (style) {
            case RAW -> pattern(simple).format(amount);
            case FORMATTED -> pattern(decimals ? "#,##0.##" : "#,##0").format(amount);
            case SHORT -> {
                List<String> suffixes = general().formatShortSuffix();
                double reduced = amount;
                int exponent = 0;

                while (exponent < suffixes.size() - 1 && Math.abs(reduced) >= 1000) {
                    reduced /= 1000;
                    exponent++;
                }

                yield pattern(simple).format(reduced) + (suffixes.isEmpty() ? "" : suffixes.get(exponent));
            }
        };
    }

    private static DecimalFormat pattern(String pattern) {
        return PATTERNS.get().computeIfAbsent(pattern, key -> new DecimalFormat(key, SYMBOLS));
    }

    private static void put(Map<String, String> placeholders,
                            String key,
                            String styled,
                            String plain,
                            String number,
                            String raw) {
        placeholders.put(key, styled);
        placeholders.put(key + "_plain", plain);
        placeholders.put(key + "_number", number);
        placeholders.put(key + "_raw", raw);
    }
}