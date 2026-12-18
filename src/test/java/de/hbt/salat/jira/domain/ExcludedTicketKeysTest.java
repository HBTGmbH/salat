package de.hbt.salat.jira.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.hbt.salat.common.exception.ErrorCode;
import de.hbt.salat.common.exception.ErrorCodeException;
import de.hbt.salat.common.exception.InvalidDataException;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;

/** The excluded tickets of a replication, as typed and as stored (#1630). */
@DisplayNameGeneration(ReplaceUnderscores.class)
class ExcludedTicketKeysTest {

  @Test
  void typed_keys_are_stored_in_upper_case_comma_separated_and_once() {
    assertThat(ExcludedTicketKeys.normalise(" abc-12, ABC-340\nabc-12;\n\nxy_z-1 ")).isEqualTo("ABC-12,ABC-340,XY_Z-1");
    assertThat(ExcludedTicketKeys.normalise("  ")).isNull();
    assertThat(ExcludedTicketKeys.normalise(null)).isNull();
  }

  @Test
  void an_entry_that_is_no_issue_key_is_refused_by_name() {
    assertThatThrownBy(() -> ExcludedTicketKeys.normalise("ABC-12, abc"))
        .isInstanceOf(InvalidDataException.class)
        .satisfies(ex -> {
          var message = ((ErrorCodeException) ex).getMessages().getFirst();
          assertThat(message.getErrorCode()).isEqualTo(ErrorCode.JI_REPLICATION_EXCLUDED_KEY_INVALID);
          assertThat(message.getArguments()).containsExactly("ABC");
        });
  }

  @Test
  void the_stored_keys_are_matched_whatever_the_case_and_nothing_matches_none() {
    var excluded = ExcludedTicketKeys.of("ABC-12,ABC-340");

    assertThat(excluded.contains("abc-12")).isTrue();
    assertThat(excluded.contains(" ABC-340 ")).isTrue();
    assertThat(excluded.contains("ABC-1")).isFalse();
    assertThat(excluded.contains(null)).isFalse();
    assertThat(ExcludedTicketKeys.of(null).isEmpty()).isTrue();
    assertThat(ExcludedTicketKeys.of(null).contains("ABC-12")).isFalse();
  }
}
