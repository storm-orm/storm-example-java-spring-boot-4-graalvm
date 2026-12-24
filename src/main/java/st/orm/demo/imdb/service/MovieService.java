package st.orm.demo.imdb.service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import st.orm.Ref;
import st.orm.demo.imdb.model.Movie;
import st.orm.demo.imdb.model.MovieView;
import st.orm.demo.imdb.model.MovieView_;
import st.orm.demo.imdb.model.Person;
import st.orm.demo.imdb.model.Principal;
import st.orm.demo.imdb.repository.MovieGenreRepository;
import st.orm.demo.imdb.repository.MovieRepository;
import st.orm.demo.imdb.repository.MovieViewRepository;
import st.orm.demo.imdb.repository.PrincipalRepository;
import st.orm.demo.imdb.repository.RatingRepository;
import st.orm.demo.imdb.repository.RelatedMovie;
import st.orm.demo.imdb.repository.WatchlistRepository;

@Service
public class MovieService {

    private static final int RELATED_MOVIES_LIMIT = 6;

    private final MovieRepository movieRepository;
    private final RatingRepository ratingRepository;
    private final MovieGenreRepository movieGenreRepository;
    private final PrincipalRepository principalRepository;
    private final MovieViewRepository movieViewRepository;
    private final WatchlistRepository watchlistRepository;

    public MovieService(MovieRepository movieRepository,
                        RatingRepository ratingRepository,
                        MovieGenreRepository movieGenreRepository,
                        PrincipalRepository principalRepository,
                        MovieViewRepository movieViewRepository,
                        WatchlistRepository watchlistRepository) {
        this.movieRepository = movieRepository;
        this.ratingRepository = ratingRepository;
        this.movieGenreRepository = movieGenreRepository;
        this.principalRepository = principalRepository;
        this.movieViewRepository = movieViewRepository;
        this.watchlistRepository = watchlistRepository;
    }

    /**
     * Loads the movie detail page and records the visit, so the movie shows
     * up in the recently-viewed section on the home page. The view insert
     * and the page reads share one transaction.
     *
     * <p>This is the one declarative example in this application: the rest of
     * the services use Storm's programmatic {@code transaction(...)} API. Both
     * run through the same Spring transaction manager, so they compose freely;
     * Storm repository calls inside this method join the @Transactional
     * transaction, and a programmatic block inside it would join as well.</p>
     */
    @Transactional
    public MovieDetail viewMovie(Ref<Movie> movieRef) {
        Movie movie = movieRepository.findByRef(movieRef).orElse(null);
        if (movie == null) {
            return null;
        }
        movieViewRepository.insert(MovieView_.builder().movie(movie).viewedAt(Instant.now()).build());

        List<CastCredit> cast = castCredits(principalRepository.findCast(movie));
        List<Person> castMembers = cast.stream().map(CastCredit::person).toList();
        List<RelatedMovie> relatedMovies = castMembers.isEmpty()
                ? List.of()
                : principalRepository.findMoviesSharingCast(castMembers, movie, RELATED_MOVIES_LIMIT);
        return new MovieDetail(
                movie,
                ratingRepository.findById(movie).orElse(null),
                movieGenreRepository.findGenres(movie),
                cast,
                relatedMovies,
                watchlistRepository.existsById(movie)
        );
    }

    /**
     * Folds the credits into one per person, at the person's first billing
     * position, with each distinct role once. The fold runs here rather than
     * in the query: a card holds a list of roles, which one row per person
     * cannot give without a JSON aggregation, and a movie has a few dozen
     * credits at most, read in billing order for the page anyway.
     */
    private static List<CastCredit> castCredits(List<Principal> credits) {
        Map<Ref<Person>, List<Principal>> creditsByPerson = credits.stream()
                .collect(Collectors.groupingBy(credit -> Ref.of(credit.person()), LinkedHashMap::new, Collectors.toList()));
        return creditsByPerson.values().stream()
                .map(personCredits -> new CastCredit(
                        personCredits.getFirst().person(),
                        personCredits.stream()
                                .map(credit -> credit.characters() != null ? credit.characters() : credit.category())
                                .distinct()
                                .toList()))
                .toList();
    }
}
