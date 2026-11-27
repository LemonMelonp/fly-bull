package cn.iocoder.yudao.module.ai.service.image;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai.dal.dataobject.image.*;
import cn.iocoder.yudao.module.ai.dal.mysql.image.*;
import cn.iocoder.yudao.module.system.api.notify.NotifyMessageSendApi;
import cn.iocoder.yudao.module.system.api.notify.dto.NotifySendSingleToUserReqDTO;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
/** 无数据库、无模型调用。 */
class AiImageGenerationNotificationTest {
 final AiImageGenerationTaskMapper tasks = mock(AiImageGenerationTaskMapper.class);
 final AiImageMapper images = mock(AiImageMapper.class);
 final NotifyMessageSendApi notifications = mock(NotifyMessageSendApi.class);
 final AiImageGenerationNotificationService service = new AiImageGenerationNotificationService();
 AiImageGenerationTaskDO task;
 AiImageDO image;
 @BeforeEach void setup() {
  TenantContextHolder.setTenantId(2L);
  ReflectionTestUtils.setField(service,"taskMapper",tasks);
  ReflectionTestUtils.setField(service,"imageMapper",images);
  ReflectionTestUtils.setField(service,"notifyApi",notifications);
  task = new AiImageGenerationTaskDO().setId(5L).setUserId(7L).setImageId(9L).setPlannedCount(2)
   .setNotificationStatus("PENDING").setRequestSnapshot("{\"notificationContext\":{\"styleName\":\"款式A\",\"batchNo\":1,\"taskId\":\"task-1\"}}");
  task.setTenantId(2L);
  image = new AiImageDO().setId(9L).setUserId(7L).setStatus(20).setPicUrls(List.of("a","b"));
  when(tasks.lockForNotification(5L)).thenReturn(task);
  when(tasks.updateById(any(AiImageGenerationTaskDO.class))).thenReturn(1);
  when(images.selectById(9L)).thenReturn(image);
  when(notifications.sendSingleMessageToAdmin(any())).thenReturn(99L);
 }
 @AfterEach void clear(){TenantContextHolder.clear();}
 @Test void completionSentOnlyOnceToSubmitter(){
  service.send(5L); service.send(5L);
  ArgumentCaptor<NotifySendSingleToUserReqDTO> c=ArgumentCaptor.forClass(NotifySendSingleToUserReqDTO.class);
  verify(notifications).sendSingleMessageToAdmin(c.capture());
  assertEquals(7L,c.getValue().getUserId());
  assertEquals("生成完成",c.getValue().getTemplateParams().get("result"));
  assertEquals(9L,c.getValue().getTemplateParams().get("imageId"));
  assertEquals("SENT",task.getNotificationStatus());
  verify(tasks).updateById(any(AiImageGenerationTaskDO.class));
 }
 @Test void runningWrongOwnerAndWrongTenantNotNotified(){
  image.setStatus(10);service.send(5L);
  image.setStatus(20).setUserId(8L);service.send(5L);
  image.setUserId(7L);task.setTenantId(3L);service.send(5L);
  verifyNoInteractions(notifications);
 }
 @Test void partialAndFailureDoNotLeakProviderError(){
  image.setStatus(30).setPicUrls(List.of("a")).setErrorMessage("provider-secret");service.send(5L);
  ArgumentCaptor<NotifySendSingleToUserReqDTO> c=ArgumentCaptor.forClass(NotifySendSingleToUserReqDTO.class);
  verify(notifications).sendSingleMessageToAdmin(c.capture());
  assertEquals("部分生成成功",c.getValue().getTemplateParams().get("result"));
  assertFalse(c.getValue().getTemplateParams().toString().contains("provider-secret"));
  reset(notifications);when(notifications.sendSingleMessageToAdmin(any())).thenReturn(100L);
  task.setNotificationStatus("PENDING");image.setPicUrls(List.of());service.send(5L);
  verify(notifications).sendSingleMessageToAdmin(c.capture());
  assertEquals("生成失败",c.getValue().getTemplateParams().get("result"));
 }
 @Test void failedSentMarkerThrowsToRollBackMessage(){
  when(tasks.updateById(any(AiImageGenerationTaskDO.class))).thenReturn(0);
  assertThrows(IllegalStateException.class,()->service.send(5L));
  assertEquals("PENDING",task.getNotificationStatus());
 }
 @Test void templateDisabledOrFailureRetainsPending(){
  when(notifications.sendSingleMessageToAdmin(any())).thenReturn(null);service.send(5L);
  assertEquals("PENDING",task.getNotificationStatus());verify(tasks,never()).updateById(any(AiImageGenerationTaskDO.class));
  when(notifications.sendSingleMessageToAdmin(any())).thenThrow(new IllegalStateException("unavailable"));
  assertThrows(IllegalStateException.class,()->service.send(5L));assertEquals("PENDING",task.getNotificationStatus());
 }
}
