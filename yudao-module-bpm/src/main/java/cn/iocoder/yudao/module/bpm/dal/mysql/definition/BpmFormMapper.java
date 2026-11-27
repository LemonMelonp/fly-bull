package cn.iocoder.yudao.module.bpm.dal.mysql.definition;


import cn.iocoder.yudao.module.bpm.controller.admin.definition.vo.form.BpmFormPageReqVO;
import cn.iocoder.yudao.module.bpm.dal.dataobject.definition.BpmFormDO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.QueryWrapperX;
import org.apache.ibatis.annotations.Mapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;

/**
 * 动态表单 Mapper
 *
 * @author 风里雾里
 */
@Mapper
public interface BpmFormMapper extends BaseMapperX<BpmFormDO> {

    default PageResult<BpmFormDO> selectPage(BpmFormPageReqVO reqVO) {
        return selectPage(reqVO, new QueryWrapperX<BpmFormDO>()
                .likeIfPresent("name", reqVO.getName())
                .orderByDesc("id"));
    }

    default int updateDraftByRevision(BpmFormDO form, Integer expectedRevision) {
        return update(null, new LambdaUpdateWrapper<BpmFormDO>()
                .eq(BpmFormDO::getId, form.getId())
                .eq(BpmFormDO::getRevision, expectedRevision)
                .set(BpmFormDO::getName, form.getName())
                .set(BpmFormDO::getStatus, form.getStatus())
                .set(BpmFormDO::getRemark, form.getRemark())
                .set(BpmFormDO::getCurrentDraftVersionId, form.getCurrentDraftVersionId())
                .set(BpmFormDO::getNextVersionNo, form.getNextVersionNo())
                .setSql("revision = revision + 1"));
    }

    default int publishByRevision(Long id, Integer expectedRevision, Long publishedVersionId) {
        return update(null, new LambdaUpdateWrapper<BpmFormDO>()
                .eq(BpmFormDO::getId, id)
                .eq(BpmFormDO::getRevision, expectedRevision)
                .set(BpmFormDO::getCurrentDraftVersionId, null)
                .set(BpmFormDO::getCurrentPublishedVersionId, publishedVersionId)
                .setSql("revision = revision + 1"));
    }

}
