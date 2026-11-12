import { useCallback, useEffect, useState } from 'react';
import { Card, Form, Input, Button, Descriptions, Typography, App, Space } from 'antd';
import { api, Settings } from '../api';

export default function SettingsPage() {
  const [info, setInfo] = useState<Settings | null>(null);
  const [saving, setSaving] = useState(false);
  const [form] = Form.useForm();
  const { message } = App.useApp();

  const load = useCallback(async () => {
    try {
      const s = await api<Settings>('/api/admin/settings');
      setInfo(s);
      form.setFieldsValue({
        abilityString: s.source.abilityString,
        externalAddr: s.proxy.externalAddr,
      });
    } catch (e) {
      message.error((e as Error).message);
    }
  }, [form, message]);

  useEffect(() => {
    load();
  }, [load]);

  const save = async () => {
    const values = await form.validateFields();
    setSaving(true);
    try {
      await api('/api/admin/settings', {
        method: 'PUT',
        body: JSON.stringify({
          abilityString: values.abilityString,
          externalAddr: values.externalAddr ?? '',
        }),
      });
      message.success('已保存并即时生效');
      load();
    } catch (e) {
      message.error((e as Error).message);
    } finally {
      setSaving(false);
    }
  };

  if (!info) return null;

  return (
    <Space direction="vertical" size="middle" style={{ width: '100%' }}>
      <Card title="运行时设置（保存后即时生效）">
        <Form form={form} layout="vertical" style={{ maxWidth: 640 }}>
          <Form.Item
            name="abilityString"
            label="上游 abilityString（控制授权频道集合）"
            extra='JSON 格式，如 {"userGroupIds":["3174"]}；修改后建议手动触发一次同步'
            rules={[
              {
                validator: (_, v) => {
                  if (!v) return Promise.resolve();
                  try {
                    JSON.parse(v);
                    return Promise.resolve();
                  } catch {
                    return Promise.reject(new Error('不是合法的 JSON'));
                  }
                },
              },
            ]}
          >
            <Input.TextArea rows={2} />
          </Form.Item>
          <Form.Item
            name="externalAddr"
            label="外部访问地址（生成播放链接用）"
            extra="留空则按请求地址自动生成，如 http://192.168.1.10:8888"
          >
            <Input placeholder="http://192.168.1.10:8888" />
          </Form.Item>
          <Button type="primary" onClick={save} loading={saving}>
            保存
          </Button>
        </Form>
      </Card>

      <Card title="服务信息（只读，修改需编辑 config.yaml 后重启）">
        <Descriptions column={1} size="small" bordered>
          <Descriptions.Item label="数据源">{info.source.provider}</Descriptions.Item>
          <Descriptions.Item label="上游地址">{info.source.apiHost}</Descriptions.Item>
          <Descriptions.Item label="同步计划">{info.source.cron}</Descriptions.Item>
          <Descriptions.Item label="直播代理">
            {info.proxy.enabled ? (
              <Typography.Text type="success">已启用</Typography.Text>
            ) : (
              <Typography.Text type="warning">未启用</Typography.Text>
            )}
          </Descriptions.Item>
          <Descriptions.Item label="当前加入组播组">{info.proxy.groupsJoined} 个</Descriptions.Item>
          <Descriptions.Item label="回看缓存">
            {info.proxy.hlsCacheEnabled ? `开启（TTL ${info.proxy.hlsCacheTTL}）` : '关闭'}
          </Descriptions.Item>
        </Descriptions>
      </Card>
    </Space>
  );
}
