package cn.iocoder.yudao.module.ai.service.image.worker;

import cn.iocoder.yudao.module.ai.dal.mysql.image.ImageWorkerAuthorizationMapper;
import cn.iocoder.yudao.module.ai.service.image.worker.ImageWorkerAuthorizationService.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

/** 独立 Bean 确保经过事务代理：挂起调用方旧快照，每次读取最新已提交状态。 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, readOnly = true)
public class ImageWorkerAuthorizationReader {
    private final ImageWorkerAuthorizationMapper mapper;

    public Credential credential(String worker) {
        return worker == null ? null : mapper.credential(worker);
    }

    public boolean authorized(String worker, Long tenant, Long model) {
        return worker != null && tenant != null && model != null && mapper.authorized(worker, tenant, model) > 0;
    }

    public List<Authorization> registry() {
        return mapper.identities().stream().map(w -> new Authorization(w.workerId(), w.enabled(),
                w.hasCredential(), List.copyOf(mapper.grants(w.workerId())))).toList();
    }
}