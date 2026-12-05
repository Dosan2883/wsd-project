package com.gamenews.reports;

import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ReportRepository extends JpaRepository<Report, Long> {
    boolean existsByReporterIdAndTargetTypeAndTargetId(long reporterId, Report.TargetType type, long targetId);
    long countByTargetTypeAndTargetId(Report.TargetType type, long targetId);
    List<Report> findByTargetTypeAndTargetIdAndStatus(Report.TargetType type, long targetId, Report.Status status);
    Page<Report> findByReporterId(long reporterId, Pageable page);

    interface Counted {
        Report getReport();
        long getReportCount();
    }

    @Query(value = """
        select r as report,
            (select count(allReports) from Report allReports
             where allReports.targetType = r.targetType and allReports.targetId = r.targetId) as reportCount
        from Report r where r.status in :statuses
        order by case when :mostReported = true then
            (select count(other) from Report other where other.targetType = r.targetType and other.targetId = r.targetId)
            else 0 end desc, r.createdAt desc, r.id desc
        """, countQuery = "select count(r) from Report r where r.status in :statuses")
    Page<Counted> inbox(@Param("statuses") List<Report.Status> statuses,
                        @Param("mostReported") boolean mostReported, Pageable page);
}
