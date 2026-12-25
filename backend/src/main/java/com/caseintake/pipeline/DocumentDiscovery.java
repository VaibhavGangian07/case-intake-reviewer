package com.caseintake.pipeline;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Finds the documents a run processes. Core documents are {@code documents/*.txt} (top level only); stretch
 * documents are {@code documents/stretch/*.txt}. A document that exists only in another format (S03 is an
 * image-only PDF) has no text to extract from: it is reported as unsupported, in the core folder always and in the
 * stretch folder when stretch documents are selected, and is never sent to the model.
 */
public final class DocumentDiscovery {

    /** Document ids become fixture paths and file names, so they are kept plain. */
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]*");

    public record SourceDocument(String id, Path text, boolean stretch) {
    }

    /**
     * @param documents   the documents to process, in id order
     * @param unsupported ids of selected documents without a text version
     */
    public record Discovery(List<SourceDocument> documents, List<String> unsupported) {
    }

    /** The documents or the setup is wrong (missing folder, unknown id, clashing ids). */
    public static final class DiscoveryException extends Exception {
        public DiscoveryException(String message) {
            super(message);
        }
    }

    private DocumentDiscovery() {
    }

    public static Discovery discover(Path documentsDir, boolean includeStretch, List<String> only)
            throws DiscoveryException, IOException {
        if (!Files.isDirectory(documentsDir)) {
            throw new DiscoveryException("documents folder not found: " + documentsDir.toAbsolutePath());
        }
        Path stretchDir = documentsDir.resolve("stretch");
        Map<String, SourceDocument> core = texts(documentsDir, false);
        Map<String, SourceDocument> stretch = texts(stretchDir, true);
        Set<String> coreOther = otherFormats(documentsDir, core.keySet());
        Set<String> stretchOther = otherFormats(stretchDir, stretch.keySet());
        for (String id : stretch.keySet()) {
            if (core.containsKey(id)) {
                throw new DiscoveryException("document id " + id + " exists both in documents/ and documents/stretch/");
            }
        }

        List<SourceDocument> documents = new ArrayList<>();
        List<String> unsupported = new ArrayList<>();
        if (only.isEmpty()) {
            documents.addAll(core.values());
            unsupported.addAll(coreOther);
            if (includeStretch) {
                documents.addAll(stretch.values());
                unsupported.addAll(stretchOther);
            }
        } else {
            for (String id : only) {
                if (core.containsKey(id)) documents.add(core.get(id));
                else if (stretch.containsKey(id)) documents.add(stretch.get(id));
                else if (coreOther.contains(id) || stretchOther.contains(id)) unsupported.add(id);
                else throw new DiscoveryException("--only: no document " + id + " in " + documentsDir);
            }
        }
        documents.sort(Comparator.comparing(SourceDocument::id));
        if (documents.isEmpty() && unsupported.isEmpty()) {
            throw new DiscoveryException("no documents to process in " + documentsDir.toAbsolutePath());
        }
        return new Discovery(List.copyOf(documents), unsupported.stream().sorted().toList());
    }

    private static Map<String, SourceDocument> texts(Path dir, boolean stretch) throws IOException, DiscoveryException {
        Map<String, SourceDocument> found = new LinkedHashMap<>();
        if (!Files.isDirectory(dir)) return found;
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : files.filter(Files::isRegularFile).sorted().toList()) {
                String name = f.getFileName().toString();
                if (!name.endsWith(".txt")) continue;
                String id = name.substring(0, name.length() - ".txt".length());
                if (!ID.matcher(id).matches()) {
                    throw new DiscoveryException("document file name is not a plain id: " + f);
                }
                found.put(id, new SourceDocument(id, f, stretch));
            }
        }
        return found;
    }

    /** Ids of files in {@code dir} that have no {@code .txt} version, e.g. {@code S03.pdf}. */
    private static Set<String> otherFormats(Path dir, Set<String> withText) throws IOException {
        Set<String> ids = new TreeSet<>();
        if (!Files.isDirectory(dir)) return ids;
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(Files::isRegularFile).map(f -> f.getFileName().toString())
                    .filter(n -> n.contains(".") && !n.startsWith("."))
                    .map(n -> n.substring(0, n.lastIndexOf('.')))
                    .filter(id -> ID.matcher(id).matches() && !withText.contains(id))
                    .forEach(ids::add);
        }
        return ids;
    }
}
