package st.orm.demo.imdb.repository;

import st.orm.GenerateMetamodel;

/**
 * Query result shape: the number of movies released in one decade,
 * e.g. 1990 -> 2412. Not backed by a database table or view, so it is a
 * plain record — deliberately not a Data type.
 */
@GenerateMetamodel
public record DecadeMovieCount(
        int decade,
        long movieCount
) {
}
