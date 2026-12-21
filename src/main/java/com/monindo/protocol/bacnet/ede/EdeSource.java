package com.monindo.protocol.bacnet.ede;

import java.io.IOException;
import java.io.InputStream;

/**
 * Where {@link Ede#readSet(EdeSource, EdeReadOptions)} finds the files of a set: in an archive, a database or memory,
 * for example. {@link Ede#readSet(java.nio.file.Path, String, EdeReadOptions) Ede.readSet} on a directory
 * needs no source.
 */
@FunctionalInterface
public interface EdeSource {

    /**
     * Opens one file of the set. The reader reads the stream to its end and closes it, on success and on failure.
     *
     * @param file the file
     * @return a new stream of the bytes of the file, or {@code null} if the set has no such file. Without a
     *         state-text, unit or object-type file, the set has an empty one; the EDE file is required.
     * @throws IOException if the file cannot be opened
     */
    InputStream open(EdeFile file) throws IOException;
}
