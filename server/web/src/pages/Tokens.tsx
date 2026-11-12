import { useCallback, useEffect, useState } from 'react';
import {
  Table,
  Button,
  Modal,
  Form,
  Input,
  Space,
  Tag,
  Typography,
  Popconfirm,
  App,
} from 'antd';
import { PlusOutlined, CopyOutlined } from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import dayjs from 'dayjs';
import { api, TokenRow } from '../api';

export default function TokensPage() {
  const [tokens, setTokens] = useState<TokenRow[]>([]);
  const [createOpen, setCreateOpen] = useState(false);
  const [plaintext, setPlaintext] = useState<string | null>(null);
  const [form] = Form.useForm();
  const { message } = App.useApp();

  const load = useCallback(async () => {
    try {
      setTokens(await api<TokenRow[]>('/api/admin/tokens'));
    } catch (e) {
      message.error((e as Error).message);
    }
  }, [message]);

  useEffect(() => {
    load();
  }, [load]);

  const create = async () => {
    const { name } = await form.validateFields();
    try {
      const res = await api<{ plaintext: string }>('/api/admin/tokens', {
        method: 'POST',
        body: JSON.stringify({ name }),
      });
      setCreateOpen(false);
      setPlaintext(res.plaintext);
      form.resetFields();
      load();
    } catch (e) {
      message.error((e as Error).message);
    }
  };

  const toggleRevoke = async (t: TokenRow) => {
    try {
      await api(`/api/admin/tokens/${t.id}`, {
        method: 'PUT',
        body: JSON.stringify({ revoked: !t.revoked }),
      });
      load();
    } catch (e) {
      message.error((e as Error).message);
    }
  };

  const remove = async (t: TokenRow) => {
    try {
      await api(`/api/admin/tokens/${t.id}`, { method: 'DELETE' });
      message.success('已删除');
      load();
    } catch (e) {
      message.error((e as Error).message);
    }
  };

  const columns: ColumnsType<TokenRow> = [
    { title: 'ID', dataIndex: 'id', width: 60 },
    { title: '设备名称', dataIndex: 'name' },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 160,
      render: (v: string) => dayjs(v).format('YYYY-MM-DD HH:mm'),
    },
    {
      title: '最后使用',
      dataIndex: 'lastUsed',
      width: 160,
      render: (v?: string) => (v ? dayjs(v).format('YYYY-MM-DD HH:mm') : '从未使用'),
    },
    {
      title: '状态',
      dataIndex: 'revoked',
      width: 90,
      render: (v: boolean) =>
        v ? <Tag color="red">已吊销</Tag> : <Tag color="green">有效</Tag>,
    },
    {
      title: '操作',
      width: 170,
      render: (_, t) => (
        <Space size="small">
          <Button size="small" onClick={() => toggleRevoke(t)} danger={!t.revoked}>
            {t.revoked ? '恢复' : '吊销'}
          </Button>
          <Popconfirm title={`确定删除「${t.name}」？关联的收藏将一并删除。`} onConfirm={() => remove(t)}>
            <Button size="small" danger>
              删除
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  return (
    <>
      <Space direction="vertical" size="middle" style={{ width: '100%' }}>
        <Typography.Text type="secondary">
          设备令牌用于手机 / TV 客户端访问播放接口，明文只在创建时显示一次。
        </Typography.Text>
        <Button type="primary" icon={<PlusOutlined />} onClick={() => setCreateOpen(true)}>
          签发令牌
        </Button>
        <Table rowKey="id" size="middle" columns={columns} dataSource={tokens} pagination={false} />
      </Space>

      <Modal
        title="签发设备令牌"
        open={createOpen}
        onOk={create}
        onCancel={() => setCreateOpen(false)}
        destroyOnClose
      >
        <Form form={form} layout="vertical">
          <Form.Item
            name="name"
            label="设备名称"
            rules={[{ required: true, message: '请输入名称，如：客厅电视' }, { max: 30 }]}
          >
            <Input placeholder="如：客厅电视 / 我的手机" maxLength={30} />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        title="令牌已创建"
        open={!!plaintext}
        onCancel={() => setPlaintext(null)}
        footer={[
          <Button key="close" onClick={() => setPlaintext(null)}>
            我已保存
          </Button>,
        ]}
      >
        <Typography.Paragraph>
          请立即复制并配置到客户端，明文不会再显示：
        </Typography.Paragraph>
        <Input.Search
          value={plaintext ?? ''}
          readOnly
          enterButton={
            <>
              <CopyOutlined /> 复制
            </>
          }
          onSearch={(v) => {
            navigator.clipboard.writeText(v).then(
              () => message.success('已复制'),
              () => message.error('复制失败，请手动选择复制'),
            );
          }}
        />
      </Modal>
    </>
  );
}
