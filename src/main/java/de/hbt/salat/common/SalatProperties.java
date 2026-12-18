package de.hbt.salat.common;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Data
@Configuration
@ConfigurationProperties(prefix = "salat")
public class SalatProperties {

  /** Where the application is reached from outside, with its scheme: the base of every link in a mail. */
  private String url;
  private String mailHost;
  private String docsUrl;
  private String apiDocsUrl;
  private Auth auth;
  private AuthService authService;
  private UiState uiState = new UiState();
  private Notifications notifications = new Notifications();
  private Etl etl = new Etl();
  private Jira jira = new Jira();
  private BookingList bookingList = new BookingList();
  private Runs runs = new Runs();
  private Vacation vacation = new Vacation();
  private Training training = new Training();
  private Secret secret = new Secret();
  private Review review = new Review();
  private Company company = new Company();


  /**
   * The absolute address of a path of the application, for a link that leaves it — in a mail above
   * all (#1505). A mail program reads an address without scheme as a relative path, so a configured
   * {@link #url} without one gets {@code https://}.
   */
  public String absoluteUrl(String path) {
    var base = url != null ? url.trim() : "";
    while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
    if (!base.isEmpty() && !base.contains("://")) base = "https://" + base;
    return base + (path.startsWith("/") ? path : "/" + path);
  }

  @Data
  public static class Auth {
    private String apiScope;
    private EasyAuth easyAuth;
    private Logout logout;

    @Data
    public static class EasyAuth {
      private String principalIdHeaderName;
      private OidcIdToken oidcIdToken;
    }

    @Data
    public static class Logout {
      private boolean enabled;
      private String logoutUrl;
    }

    @Data
    public static class OidcIdToken {
      private String principalClaimName;
      private String principalIdClaimName;
      private String headerName;
    }
  }

  @Data
  public static class AuthService {
    private Duration cacheExpiry;
  }

  @Data
  public static class UiState {
    private String signingKey;
  }

  @Data
  public static class Notifications {
    private int retentionDays = 30;
    private int bellLimit = 10;
    /** The sender of a notification mail no person caused (#828): a budget alert, a new achievement. */
    private String emailFrom = "noreply@salat.local";
  }

  /** The booking list (#1092) — and with its limit every other list that offers one (#1380). */
  @Data
  public static class BookingList {
    /**
     * How many rows the entry "Alle" of the limit select shows at most (#1153), in every list with a limit
     * ({@code ListLimits}). A wide period without any other filter would otherwise render every booking the user may
     * read. Beyond this many hits the list says it is cut; the sums and the spreadsheet still count every hit.
     */
    private int allMaxRows = 10_000;
  }

  @Data
  public static class Etl {
    /** Whether this environment runs ETL at all, scheduled or by hand (#1458, {@code EtlSwitch}). */
    private boolean enabled = true;
    private History history = new History();

    @Data
    public static class History {
      private int retentionDays = 14;
    }
  }

  /** The runs that hold a {@code RUNNING} row as their lock: ETL run and JIRA replication (#1300). */
  @Data
  public static class Runs {
    /**
     * How long a finished run keeps trying to write its outcome while the database is unreachable
     * ({@code RunFinisher}). The value stands in {@code application.yaml}.
     */
    private Duration finishRetryMax;
  }

  /**
   * The vacation order and its suborders without a calculated entitlement (#1341, → {@code SpecialOrders}).
   * Named by sign in {@code application.yaml}; empty means the role is off.
   */
  @Data
  public static class Vacation {
    private String customerorderSign;
    /** Complete order signs ({@code URLAUB/Sonderurlaub}) of suborders of the vacation order. */
    private List<String> doNotCalculateSigns = new ArrayList<>();
  }

  /** The suborders of the regular training (#1341, → {@code SpecialOrders}), and its benchmark (#827). */
  @Data
  public static class Training {
    /** Complete order signs ({@code i976/FORTBILDUNG}). */
    private List<String> regularSuborderSigns = new ArrayList<>();
    /** By more working days than these the median has to lie above the own training to be highlighted. */
    private int medianHighlightDays = 4;
  }

  @Data
  public static class Jira {
    /** Whether this environment talks to JIRA at all (#1458, {@code JiraSwitch}). */
    private boolean enabled = true;
    private History history = new History();
    private OAuth oauth = new OAuth();

    /** The run history of the replications (#1282). */
    @Data
    public static class History {
      private int retentionDays = 14;
    }

    /**
     * The app Salat is registered as at Atlassian, for replications that connect an Atlassian account
     * (#1417, → ADR-0038 §7). Endpoints stand in {@code application.yaml}, the redirect URI per profile,
     * client id and client secret only in the environment ({@code SALAT_JIRA_OAUTH_CLIENTID},
     * {@code SALAT_JIRA_OAUTH_CLIENTSECRET}). Without them the form does not offer to connect.
     */
    @Data
    public static class OAuth {
      private String clientId;
      @ToString.Exclude
      private String clientSecret;
      /** Fixed per environment, not derived from the request: behind the proxy the host need not be the public one. */
      private String redirectUri;
      private String authorizationUri;
      private String tokenUri;
    }
  }

  /**
   * The keys of the secret store (#1432, → ADR-0038): {@code SALAT_SECRET_ACTIVEKEYID} and one
   * {@code SALAT_SECRET_KEYS_<ID>} per key, a Base64 encoded 256-bit AES key each. Only ever from the
   * environment, never from an {@code application*.yaml} — {@code SecretKeyConfigurationTest} checks
   * the files. Without an active key the application starts, but stores no secret.
   */
  @Data
  public static class Secret {
    /** The key new values are encrypted with. Lower case letters and digits only. */
    private String activeKeyId;
    /** By key id. A key that is no longer active stays until the start has encrypted its rows anew. */
    @ToString.Exclude
    private Map<String, String> keys = new HashMap<>();
  }

  /**
   * The company itself as a customer (#1626, → {@code OwnCompany}): internal orders run on it. Named by
   * short name in {@code application.yaml}; empty means the role is off.
   */
  @Data
  public static class Company {
    private String customerShortname;
  }

  /**
   * The personal year review (#1626): which year it is for and from which day on it is shown. Both
   * stand in {@code application.yaml} and are moved on every December; without a day the review is
   * off.
   */
  @Data
  public static class Review {
    /** The year the review is for; earlier years stay readable. */
    private int year;
    /** The first day the review, its menu entry and its hint are shown; {@code null} keeps it off. */
    private LocalDate availableFrom;
  }

}
