package de.hbt.salat.dailyreport.persistence;

import static de.hbt.salat.common.GlobalConstants.INVOICE_YES;

import jakarta.persistence.QueryHint;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.hibernate.jpa.HibernateHints;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;
import de.hbt.salat.dailyreport.domain.AccountBooking;
import de.hbt.salat.dailyreport.domain.CompanyBookingFigures;
import de.hbt.salat.dailyreport.domain.MonthlyReportedMinutes;
import de.hbt.salat.dailyreport.domain.ReportedMinutes;
import de.hbt.salat.dailyreport.domain.ReviewBooking;
import de.hbt.salat.dailyreport.domain.Timereport;

@Repository
public interface TimereportRepository extends CrudRepository<Timereport, Long>, JpaSpecificationExecutor<Timereport> {

  /**
   * Restricts a sum to the bookings that are working time (#463): standby is booked like any other
   * time but counts towards no working time sum. The type of the suborder wins over the one of its
   * customer order, and no type at all is a standard order — the same fallback
   * {@code Suborder#getEffectiveOrderType} applies, expressed in JPQL.
   */
  String IS_WORKING_TIME = """
      and (case when tr.employeeorder.suborder.orderType is not null then tr.employeeorder.suborder.orderType
                else tr.employeeorder.suborder.customerorder.orderType end
           is distinct from de.hbt.salat.order.domain.OrderType.BEREITSCHAFT)
      """;

  /** The bookings as „Meine Konten“ reads them (#1514), joined along the order tree to the customer. */
  String ACCOUNT_BOOKINGS = """
      select new de.hbt.salat.dailyreport.domain.AccountBooking(eo.id, so.id, t.referenceday.refdate, t.duration,
          t.training, so.completeOrderSign, cu.shortname, t.taskdescription)
      from Timereport t join t.employeeorder eo join eo.suborder so join so.customerorder co join co.customer cu
      """;

  /**
   * The bookings of the contract in the range, as {@link #findAllByEmployeecontractIdAndReferencedayBetween}
   * orders them: by day, customer order and suborder.
   */
  @Query(ACCOUNT_BOOKINGS + """
      where t.deleted = false and eo.employeecontract.id = :employeecontractId
      and t.referenceday.refdate between :begin and :end
      order by t.referenceday.refdate asc, co.sign asc, so.sign asc
      """)
  List<AccountBooking> findAccountBookingsOfContractBetween(long employeecontractId, LocalDate begin, LocalDate end);

  /** The bookings on those of the employee orders that belong to the contract, in the range, by day. */
  @Query(ACCOUNT_BOOKINGS + """
      where t.deleted = false and eo.employeecontract.id = :employeecontractId and eo.id in :employeeorderIds
      and t.referenceday.refdate between :begin and :end
      order by t.referenceday.refdate asc
      """)
  List<AccountBooking> findAccountBookingsOfEmployeeordersBetween(long employeecontractId,
      Collection<Long> employeeorderIds, LocalDate begin, LocalDate end);

  @QueryHints(value = {
          @QueryHint(name = HibernateHints.HINT_CACHEABLE, value = "true"),
          @QueryHint(name = HibernateHints.HINT_CACHE_REGION, value = "TimereportRepository.findAllByEmployeecontractIdAndReferencedayRefdate")
    }
  )
  @Query("select t from Timereport t where t.deleted = false and t.employeeorder.employeecontract.id = :employeecontractId and t.referenceday.refdate = :refDate")
  List<Timereport> findAllByEmployeecontractIdAndReferencedayRefdate(long employeecontractId, LocalDate refDate);

  /**
   * The given bookings in one statement. Callers that hold a set of ids — the budget module holds
   * the ids of the bookings assigned to a plan (#974) — would otherwise ask for them one by one.
   * Deleted bookings are left out, as everywhere: their assignments are cleaned up on delete.
   */
  @Query("select t from Timereport t where t.deleted = false and t.id in :ids")
  List<Timereport> findAllByIdIn(Collection<Long> ids);

  @Query("select t from Timereport t where t.deleted = false and t.employeeorder.employeecontract.id = :employeecontractId and t.referenceday.refdate >= :refDate")
  List<Timereport> findAllByEmployeecontractIdAndReferencedayRefdateIsGreaterThanEqual(long employeecontractId, LocalDate refDate);

  @Query("select t from Timereport t where t.deleted = false and t.status = :status and t.employeeorder.employeecontract.id = :employeecontractId and t.referenceday.refdate <= :refDate")
  List<Timereport> findAllByEmployeecontractIdAndStatusAndReferencedayRefdateIsLessThanEqual(long employeecontractId, String status, LocalDate refDate);

  @QueryHints(value = {
          @QueryHint(name = HibernateHints.HINT_CACHEABLE, value = "true"),
          @QueryHint(name = HibernateHints.HINT_CACHE_REGION, value = "TimereportRepository.findAllByEmployeecontractIdAndReferencedayBetween")
    }
  )
  @Query("""
      select t from Timereport t
      where t.deleted = false and t.employeeorder.employeecontract.id = :employeecontractId
        and t.referenceday.refdate >= coalesce(:begin, t.referenceday.refdate) and t.referenceday.refdate <= coalesce(:end, t.referenceday.refdate)
      order by t.employeeorder.employeecontract.employee.sign asc,
      t.referenceday.refdate asc,
      t.employeeorder.suborder.customerorder.sign asc,
      t.employeeorder.suborder.sign asc
      """)
  List<Timereport> findAllByEmployeecontractIdAndReferencedayBetween(long employeecontractId, LocalDate begin, LocalDate end);

  @Query("""
      select t from Timereport t
      where t.deleted = false and t.employeeorder.id = :employeeorderId
        and t.referenceday.refdate >= coalesce(:begin, t.referenceday.refdate) and t.referenceday.refdate <= coalesce(:end, t.referenceday.refdate)
      order by t.referenceday.refdate asc
      """)
  List<Timereport> findAllByEmployeeorderIdAndReferencedayBetween(long employeeorderId, LocalDate begin, LocalDate end);

  @Query("""
      select t from Timereport t
      where t.deleted = false and t.employeeorder.employeecontract.id = :employeecontractId
      and (t.referenceday.refdate < t.employeeorder.employeecontract.validFrom
      or t.employeeorder.employeecontract.validUntil is not null and t.referenceday.refdate > t.employeeorder.employeecontract.validUntil)
      order by t.referenceday.refdate asc, t.employeeorder.suborder.customerorder.sign asc, t.employeeorder.suborder.sign asc
      """)
  List<Timereport> findAllByEmployeecontractIdAndInvalidRegardingEmployeecontractValidity(long employeecontractId);

  @Query("""
      select t from Timereport t
      where t.deleted = false and t.employeeorder.employeecontract.id = :employeecontractId
      and (t.referenceday.refdate < t.employeeorder.fromDate
      or t.employeeorder.untilDate is not null and t.referenceday.refdate > t.employeeorder.untilDate)
      order by t.referenceday.refdate asc, t.employeeorder.suborder.customerorder.sign asc, t.employeeorder.suborder.sign asc
      """)
  List<Timereport> findAllByEmployeecontractIdAndInvalidRegardingEmployeeorderValidity(long employeecontractId);

  /**
   * The customer orders anything was booked on in the period (#779). Signs rather than orders,
   * because the caller uses them to decide what to evaluate, not to display them — and one query
   * instead of loading every booking of the period only to throw the bookings away.
   */
  @Query("""
      select distinct t.employeeorder.suborder.customerorder.sign from Timereport t
      where t.deleted = false and t.referenceday.refdate between :from and :until
      """)
  List<String> findDistinctCustomerorderSignsBetween(LocalDate from, LocalDate until);

  /**
   * The days in {@code [from, until]} on which the contract has at least one booking (#1124), each
   * once. Every status and every order type counts, an absence as much as project work: the
   * question is whether anything was booked, not what. Dates rather than bookings, because the
   * caller only asks which days are empty — and without the per-row READ filter of
   * {@code TimereportDAO}, under which a booking the viewer may not read would look like a gap.
   * Whoever calls this answers for the authorization.
   */
  @Query("""
      select distinct t.referenceday.refdate from Timereport t
      where t.deleted = false and t.employeeorder.employeecontract.id = :employeecontractId
        and t.referenceday.refdate between :from and :until
      """)
  List<LocalDate> findBookedDaysBetween(long employeecontractId, LocalDate from, LocalDate until);

  @Query("select sum(tr.duration) from Timereport tr "
      + "where tr.deleted = false and tr.employeeorder.suborder.id = :suborderId and tr.employeeorder.employeecontract.id = :employeecontractId")
  Optional<Long> getReportedMinutesForSuborderAndEmployeeContract(long suborderId, long employeecontractId);

  @Query("select sum(tr.duration) from Timereport tr "
      + "where tr.deleted = false and tr.employeeorder.suborder.id = :suborderId and tr.employeeorder.employeecontract.id = :employeecontractId "
      + "and tr.referenceday.refdate > :after")
  Optional<Long> getReportedMinutesForSuborderAndEmployeeContractAfter(long suborderId, long employeecontractId,
      LocalDate after);

  @Query("select sum(tr.duration) from Timereport tr "
      + "where tr.deleted = false and tr.employeeorder.suborder.invoice = '" + INVOICE_YES + "' and tr.employeeorder.suborder.customerorder.id = :customerorderId")
  Optional<Long> getReportedMinutesForCustomerorder(long customerorderId);

  @Query("""
      select sum(tr.duration) from Timereport tr
      where tr.deleted = false and tr.employeeorder.suborder.id in (:ids)
  """)
  Optional<Long> getReportedMinutesForSuborders(List<Long> ids);

  @Query("""
      select sum(tr.duration) from Timereport tr
      where tr.deleted = false and tr.referenceday.refdate >= coalesce(:begin, tr.referenceday.refdate) and tr.referenceday.refdate <= coalesce(:end, tr.referenceday.refdate)
      and tr.employeeorder.suborder.id = :suborderId
  """)
  Optional<Long> getReportedMinutesForSuborderAndBetween(long suborderId, LocalDate begin, LocalDate end);

  @Query("""
      select sum(tr.duration) from Timereport tr
      where tr.deleted = false and tr.referenceday.refdate >= coalesce(:begin, tr.referenceday.refdate) and tr.referenceday.refdate <= coalesce(:end, tr.referenceday.refdate)
      and tr.employeeorder.id = :employeeorderId
  """)
  Optional<Long> getReportedMinutesForEmployeeorderAndBetween(long employeeorderId, LocalDate begin, LocalDate end);

  @Query("""
      select sum(tr.duration) from Timereport tr
      where tr.deleted = false and tr.employeeorder.id = :employeeorderId
  """)
  Optional<Long> getReportedMinutesForEmployeeorder(long employeeorderId);

  /**
   * The booked working time of the contract in the range and, over the same bookings, the time surcharge
   * credit (#1469) the overtime account adds to it. Standby carries no flag; the filter keeps both sums in
   * line all the same.
   */
  @Query("""
      select new de.hbt.salat.dailyreport.domain.ReportedMinutes(sum(tr.duration), sum(tr.surchargeCredit))
      from Timereport tr
      where tr.deleted = false and tr.employeeorder.employeecontract.id = :employeecontractId
      and tr.referenceday.refdate >= coalesce(:begin, tr.referenceday.refdate) and tr.referenceday.refdate <= coalesce(:end, tr.referenceday.refdate)
  """ + IS_WORKING_TIME)
  ReportedMinutes getReportedMinutesForEmployeecontractAndBetween(long employeecontractId, LocalDate begin, LocalDate end);

  @Query("""
      select new de.hbt.salat.dailyreport.domain.MonthlyReportedMinutes(
             extract(year from tr.referenceday.refdate),
             extract(month from tr.referenceday.refdate),
             sum(tr.duration),
             sum(tr.surchargeCredit))
      from Timereport tr
      where tr.deleted = false and tr.employeeorder.employeecontract.id = :employeecontractId
      and tr.referenceday.refdate >= :begin and tr.referenceday.refdate <= :end
  """ + IS_WORKING_TIME + """
      group by extract(year from tr.referenceday.refdate), extract(month from tr.referenceday.refdate)
  """)
  List<MonthlyReportedMinutes> getReportedMinutesByMonthForEmployeecontract(long employeecontractId, LocalDate begin, LocalDate end);

  @Query("select t from Timereport t where t.deleted = false and t.employeeorder.employeecontract.id = :employeecontractId")
  List<Timereport> findAllByEmployeecontractId(long employeecontractId);

  @Query("""
      select t from Timereport t where t.deleted = false and t.employeeorder.id = :employeeorderId
      and t.referenceday.refdate = :refDate
  """)
  List<Timereport> findAllByEmployeeorderIdAndReferencedayRefdate(long employeeorderId, LocalDate refDate);

  @Query("""
      select tr.employeeorder.suborder.customerorder.id, sum(tr.duration) from Timereport tr
      where tr.deleted = false and tr.employeeorder.suborder.customerorder.id in (:ids) group by tr.employeeorder.suborder.customerorder.id
  """)
  List<Long[]> getReportedMinutesForCustomerordersAsMap(List<Long> ids);

  @Query("""
      select tr.employeeorder.suborder.id, sum(tr.duration) from Timereport tr
      where tr.deleted = false and tr.employeeorder.suborder.id in (:ids) group by tr.employeeorder.suborder.id
  """)
  List<Long[]> getReportedMinutesForSubordersAsMap(List<Long> ids);

  @Query("""
      select tr.employeeorder.id, sum(tr.duration) from Timereport tr
      where tr.deleted = false and tr.employeeorder.id in (:ids) group by tr.employeeorder.id
  """)
  List<Long[]> getReportedMinutesForEmployeeordersAsMap(List<Long> ids);

  /**
   * Every ticket reference of every booking on the given suborders (#1007, #1326), one row per booking
   * and reference with the duration of the whole booking — {@code TicketDaySums} splits it among the
   * references and sums per day and ticket, the shape a JIRA worklog has: one number per day and ticket,
   * made up of the shares of the people who booked, each named by the sign of the employee (#1408).
   * No name, no task description — the sign is all the row says about the person. Ordered by booking
   * and position, so the references of a booking come together and in their order.
   *
   * <p>The path to the sign runs over the employee order and the employee contract into the
   * employee — {@code order} and {@code employee}, both import-legal for dailyreport (→ ADR-0021).
   *
   * <p>The whole period is read on every run rather than only the days that changed since the
   * last one. A booking is soft-deleted through {@code @SQLDelete}, which writes nothing but
   * {@code deleted = true} — {@code lastupdate} is not moved, because the auditing listener does
   * not run on a delete. A deleted booking is therefore recognisable by no timestamp at all, and
   * exactly its disappearance has to lower the sum. Comparing full sums against what was last
   * written sidesteps that: what is gone is simply not in the answer.
   *
   * <p>With {@code invoiceableOnly} only bookings on invoiceable suborders count (#1218) — the same
   * {@code invoice = 'Y'} the billable filter of the booking list asks for. A booking that drops
   * out this way is gone from the sum just like a deleted one, which is what lowers or removes the
   * worklogs already written for it.
   */
  @Query("""
      select new de.hbt.salat.dailyreport.persistence.BookedTicketReference(
             tr.id,
             tr.referenceday.refdate,
             index(ref),
             ref,
             tr.duration,
             tr.employeeorder.employeecontract.employee.sign)
      from Timereport tr join tr.ticketReferences ref
      where tr.deleted = false
        and tr.employeeorder.suborder.id in (:suborderIds)
        and tr.referenceday.refdate >= :from and tr.referenceday.refdate <= :until
        and (:invoiceableOnly = false or tr.employeeorder.suborder.invoice = 'Y')
      order by tr.id, index(ref)
  """)
  List<BookedTicketReference> getBookedTicketReferences(Collection<Long> suborderIds, LocalDate from, LocalDate until,
                                                        boolean invoiceableOnly);

  /**
   * Every booking of the person in the period, over all their contracts, for the year review (#1626):
   * plain values along the order tree to the customer, with the effective order type and the daily
   * working time of the contract, so that the cards can tell absence from work and count vacation in
   * days. By day, so that the first booking of the year comes first. No per-row READ filter: the
   * caller asks for the own bookings, or is a manager.
   */
  @Query("""
      select new de.hbt.salat.dailyreport.domain.ReviewBooking(t.referenceday.refdate, t.created, t.duration,
          co.id, co.sign, co.description, cu.id, cu.shortname, so.id,
          case when so.orderType is not null then so.orderType else co.orderType end,
          t.taskdescription, ec.dailyWorkingTimeMinutes)
      from Timereport t join t.employeeorder eo join eo.employeecontract ec join eo.suborder so
          join so.customerorder co join co.customer cu
      where t.deleted = false and ec.employee.id = :employeeId
        and t.referenceday.refdate between :from and :until
      order by t.referenceday.refdate, t.id
      """)
  List<ReviewBooking> findReviewBookingsOfEmployeeBetween(long employeeId, LocalDate from, LocalDate until);

  /**
   * What everybody booked together on standard orders in the period (#1626): sums over all people
   * for the one card of the year review that is the same for everyone - no hours, no person.
   * Absence and standby stay out, as in the personal cards.
   */
  @Query("""
      select new de.hbt.salat.dailyreport.domain.CompanyBookingFigures(count(t), count(distinct ec.employee.id),
          count(distinct co.id), coalesce(sum(length(t.taskdescription)), 0))
      from Timereport t join t.employeeorder eo join eo.employeecontract ec join eo.suborder so join so.customerorder co
      where t.deleted = false and t.referenceday.refdate between :from and :until
        and (coalesce(so.orderType, co.orderType) is null
             or coalesce(so.orderType, co.orderType) = de.hbt.salat.order.domain.OrderType.STANDARD)
      """)
  CompanyBookingFigures getCompanyBookingFiguresBetween(LocalDate from, LocalDate until);

  /** Every ticket reference of every booking of the person in the period, one per booking and reference (#1626). */
  @Query("""
      select ref from Timereport t join t.ticketReferences ref join t.employeeorder eo
      where t.deleted = false and eo.employeecontract.employee.id = :employeeId
        and t.referenceday.refdate between :from and :until
      """)
  List<String> findTicketReferencesOfEmployeeBetween(long employeeId, LocalDate from, LocalDate until);

  @Modifying
  @NativeQuery("DELETE FROM timereport WHERE employeeorder_id = :employeeorderId and deleted = true")
  int hardDeleteSoftDeletedByEmployeeorderId(long employeeorderId);

  @Query("""
      select sum(tr.duration) from Timereport tr
      where tr.deleted = false and tr.employeeorder.id = :employeeorderId
      and tr.referenceday.refdate >= coalesce(:begin, tr.referenceday.refdate) and tr.referenceday.refdate <= coalesce(:end, tr.referenceday.refdate)
  """)
  Optional<Long> getReportedMinutesForEmployeeorder(long employeeorderId, LocalDate begin, LocalDate end);
}
