package com.caseintake.catalog;

import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * A catalog regular expression that matches the way the supplied checker matches it:
 * Python's {@code re.match(pattern, value)} on a str, with no flags.
 *
 * <p>Python and Java regexes differ in ways that would make us reject values the checker accepts, or the
 * reverse. Three are handled by Java settings:
 * <ul>
 *   <li>{@code re.match} anchors at the start only, so {@link #matches} uses {@code lookingAt()}, not
 *       {@code matches()}: {@code [A-Z]{2}} accepts {@code "GBR"}.</li>
 *   <li>{@link Pattern#UNIX_LINES}: only {@code \n} ends a line, so {@code $} also matches before one final
 *       {@code \n} and {@code .} matches everything except {@code \n}, as in Python.</li>
 *   <li>{@link Pattern#UNICODE_CHARACTER_CLASS}: {@code \d} means any Unicode decimal digit, and inline
 *       {@code (?i)} folds case the Unicode way (the Kelvin sign matches {@code k}), as in Python.</li>
 * </ul>
 * The rest differ in meaning, so {@link #translate} rewrites them before compiling:
 * <ul>
 *   <li>{@code \w}, {@code \W}, {@code \b}, {@code \B}: Python's word characters are letters, numbers and
 *       {@code _} ({@code str.isalnum()}); Java's also include combining marks.</li>
 *   <li>{@code \s}, {@code \S}: Python's whitespace ({@code str.isspace()}) also includes the separators
 *       {@code \x1c}-{@code \x1f}.</li>
 *   <li>{@code \Z}: the absolute end in Python, which Java spells {@code \z}.</li>
 *   <li>Inside a character class, Python takes {@code [} and {@code &} literally; Java reads nested classes
 *       and {@code &&} intersections, so both are escaped. A {@code ]} right after the opening {@code [} or
 *       {@code [^} is literal in Python and is escaped too.</li>
 * </ul>
 * Python syntax Java does not know, such as {@code (?P<name>...)}, makes {@link #compile} fail, so a catalog
 * that uses it is rejected at load time instead of being matched differently.
 */
public record PythonPattern(String source, Pattern compiled) {

    private static final String WORD = "\\p{L}\\p{N}_";
    private static final String WORD_CLASS = "[" + WORD + "]";
    private static final String SPACE = "\\s\\x1c-\\x1f";

    public static PythonPattern compile(String source) throws PatternSyntaxException {
        return new PythonPattern(source,
                Pattern.compile(translate(source), Pattern.UNIX_LINES | Pattern.UNICODE_CHARACTER_CLASS));
    }

    /** Two patterns are equal when their sources are: the compiled form is derived from the source. */
    @Override
    public boolean equals(Object o) {
        return o instanceof PythonPattern other && source.equals(other.source);
    }

    @Override
    public int hashCode() {
        return source.hashCode();
    }

    @Override
    public String toString() {
        return source;
    }

    /** True when Python's {@code re.match(source, value)} would return a match. */
    public boolean matches(String value) {
        return compiled.matcher(value).lookingAt();
    }

    /** Rewrites the Python constructs whose Java meaning differs; see the class comment. */
    static String translate(String python) {
        StringBuilder java = new StringBuilder(python.length() + 16);
        boolean inClass = false;
        int i = 0;
        while (i < python.length()) {
            char c = python.charAt(i);
            if (c == '\\' && i + 1 < python.length()) {
                char e = python.charAt(i + 1);
                switch (e) {
                    case 'w' -> java.append(WORD_CLASS);
                    case 'W' -> java.append("[^").append(WORD).append(']');
                    case 's' -> java.append('[').append(SPACE).append(']');
                    case 'S' -> java.append("[^").append(SPACE).append(']');
                    case 'b' -> java.append(inClass ? "\\x08" // inside a class, Python's \b is a backspace
                            : "(?:(?<=" + WORD_CLASS + ")(?!" + WORD_CLASS + ")|(?<!" + WORD_CLASS + ")(?=" + WORD_CLASS + "))");
                    case 'B' -> java.append(inClass ? "\\B"
                            : "(?:(?<=" + WORD_CLASS + ")(?=" + WORD_CLASS + ")|(?<!" + WORD_CLASS + ")(?!" + WORD_CLASS + "))");
                    case 'Z' -> java.append(inClass ? "\\Z" : "\\z");
                    default -> java.append(c).append(e); // any other escape means the same in both
                }
                i += 2;
            } else if (inClass) {
                switch (c) {
                    case ']' -> {
                        inClass = false;
                        java.append(c);
                    }
                    case '[' -> java.append("\\[");
                    case '&' -> java.append("\\&");
                    default -> java.append(c);
                }
                i++;
            } else if (c == '[') {
                java.append(c);
                i++;
                if (i < python.length() && python.charAt(i) == '^') {
                    java.append('^');
                    i++;
                }
                if (i < python.length() && python.charAt(i) == ']') {
                    java.append("\\]");
                    i++;
                }
                inClass = true;
            } else {
                java.append(c);
                i++;
            }
        }
        return java.toString();
    }
}
