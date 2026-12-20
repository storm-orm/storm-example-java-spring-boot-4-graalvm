package st.orm.demo.imdb.repository;

import java.math.BigDecimal;
import st.orm.GenerateMetamodel;
import st.orm.demo.imdb.model.Movie;
import st.orm.demo.imdb.model.Principal;

/**
 * Query result shape: one movie in a person's filmography — the credit
 * itself (which carries the role), the movie, and the movie's rating for
 * sorting and display. Not backed by a database table or view, so it is a
 * plain record — deliberately not a Data type.
 */
@GenerateMetamodel
public record FilmographyEntry(
        Principal principal,
        Movie movie,
        BigDecimal averageRating
) {
}
