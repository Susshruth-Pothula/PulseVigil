package io.github.susshruthpothula.pulsevigil.monitor;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MonitorRepository extends JpaRepository<Monitor, Long> {

    List<Monitor> findAllByOrderByIdAsc();
}
