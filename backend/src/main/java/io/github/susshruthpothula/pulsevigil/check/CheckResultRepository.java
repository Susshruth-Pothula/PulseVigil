package io.github.susshruthpothula.pulsevigil.check;

import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CheckResultRepository extends JpaRepository<CheckResult, CheckResultId> {

    List<CheckResult> findByMonitorIdOrderByCheckedAtDesc(Long monitorId, Pageable pageable);

    List<CheckResult> findByMonitorIdAndCheckedAtAfter(Long monitorId, Instant after);
}
