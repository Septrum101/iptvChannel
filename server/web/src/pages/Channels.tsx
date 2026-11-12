import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Table,
  Input,
  Tabs,
  Switch,
  Button,
  Space,
  Tag,
  Modal,
  Form,
  Drawer,
  Typography,
  Timeline,
  DatePicker,
  App,
} from 'antd';
import { SearchOutlined, EditOutlined, ScheduleOutlined } from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import dayjs, { Dayjs } from 'dayjs';
import { api, AdminChannel, Program } from '../api';

const CATEGORIES = ['全部', '央视', '卫视', '本地', '超高清', '其他'];
const CATEGORY_COLORS: Record<string, string> = {
  央视: 'red',
  卫视: 'orange',
  本地: 'green',
  超高清: 'purple',
  其他: 'default',
};

export default function ChannelsPage() {
  const [channels, setChannels] = useState<AdminChannel[]>([]);
  const [category, setCategory] = useState('全部');
  const [search, setSearch] = useState('');
  const [renameTarget, setRenameTarget] = useState<AdminChannel | null>(null);
  const [epgTarget, setEpgTarget] = useState<AdminChannel | null>(null);
  const [epgDate, setEpgDate] = useState<Dayjs>(dayjs());
  const [programs, setPrograms] = useState<Program[]>([]);
  const [epgLoading, setEpgLoading] = useState(false);
  const [form] = Form.useForm();
  const { message } = App.useApp();

  const load = useCallback(async () => {
    try {
      setChannels(await api<AdminChannel[]>('/api/admin/channels'));
    } catch (e) {
      message.error((e as Error).message);
    }
  }, [message]);

  useEffect(() => {
    load();
  }, [load]);

  const filtered = useMemo(
    () =>
      channels.filter(
        (ch) =>
          (category === '全部' || ch.category === category) &&
          (search === '' || ch.name.includes(search) || ch.uuid.includes(search)),
      ),
    [channels, category, search],
  );

  const toggleEnabled = async (ch: AdminChannel, enabled: boolean) => {
    try {
      await api(`/api/admin/channels/${ch.uuid}`, {
        method: 'PUT',
        body: JSON.stringify({ enabled }),
      });
      ch.enabled = enabled;
      setChannels([...channels]);
    } catch (e) {
      message.error((e as Error).message);
    }
  };

  const submitRename = async () => {
    if (!renameTarget) return;
    const { customName } = await form.validateFields();
    try {
      await api(`/api/admin/channels/${renameTarget.uuid}`, {
        method: 'PUT',
        body: JSON.stringify({ customName }),
      });
      message.success('已保存');
      setRenameTarget(null);
      load();
    } catch (e) {
      message.error((e as Error).message);
    }
  };

  const loadEpg = useCallback(
    async (ch: AdminChannel, date: Dayjs) => {
      setEpgLoading(true);
      try {
        const res = await api<{ programs: Program[] }>(
          `/api/admin/epg?uuid=${encodeURIComponent(ch.uuid)}&date=${date.format('YYYY-MM-DD')}`,
        );
        setPrograms(res.programs ?? []);
      } catch (e) {
        message.error((e as Error).message);
      } finally {
        setEpgLoading(false);
      }
    },
    [message],
  );

  const columns: ColumnsType<AdminChannel> = [
    { title: '频道号', dataIndex: 'num', width: 80 },
    {
      title: '频道名称',
      dataIndex: 'name',
      render: (_, ch) => (
        <Space>
          <span>{ch.customName || ch.name}</span>
          {ch.customName && (
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              ({ch.name})
            </Typography.Text>
          )}
        </Space>
      ),
    },
    {
      title: '分类',
      dataIndex: 'category',
      width: 90,
      render: (cat: string) => <Tag color={CATEGORY_COLORS[cat] ?? 'default'}>{cat}</Tag>,
    },
    { title: '清晰度', dataIndex: 'resolutions', width: 80, render: (n: number) => `${n} 路` },
    {
      title: '组播地址',
      dataIndex: 'multicastHost',
      width: 200,
      render: (v: string) => (
        <Typography.Text copyable={{ text: v }} style={{ fontSize: 12 }}>
          {v}
        </Typography.Text>
      ),
    },
    {
      title: '回看',
      dataIndex: 'isShowBack',
      width: 70,
      render: (v: boolean) => (v ? <Tag color="blue">支持</Tag> : <Tag>无</Tag>),
    },
    {
      title: '启用',
      dataIndex: 'enabled',
      width: 80,
      render: (_, ch) => (
        <Switch size="small" checked={ch.enabled} onChange={(v) => toggleEnabled(ch, v)} />
      ),
    },
    {
      title: '操作',
      width: 150,
      render: (_, ch) => (
        <Space size="small">
          <Button
            size="small"
            icon={<EditOutlined />}
            onClick={() => {
              setRenameTarget(ch);
              form.setFieldsValue({ customName: ch.customName });
            }}
          >
            重命名
          </Button>
          <Button
            size="small"
            icon={<ScheduleOutlined />}
            onClick={() => {
              setEpgTarget(ch);
              loadEpg(ch, epgDate);
            }}
          >
            节目单
          </Button>
        </Space>
      ),
    },
  ];

  return (
    <Space direction="vertical" size="middle" style={{ width: '100%' }}>
      <Space wrap>
        <Input
          allowClear
          prefix={<SearchOutlined />}
          placeholder="搜索频道名称 / UUID"
          style={{ width: 260 }}
          onChange={(e) => setSearch(e.target.value)}
        />
        <Typography.Text type="secondary">共 {filtered.length} 个频道</Typography.Text>
      </Space>

      <Tabs
        activeKey={category}
        onChange={setCategory}
        items={CATEGORIES.map((cat) => ({
          key: cat,
          label: `${cat}${cat === '全部' ? ` (${channels.length})` : ` (${channels.filter((c) => c.category === cat).length})`}`,
        }))}
      />

      <Table
        rowKey="uuid"
        size="middle"
        columns={columns}
        dataSource={filtered}
        pagination={{ pageSize: 20, showSizeChanger: false }}
      />

      <Modal
        title={`重命名「${renameTarget?.name ?? ''}」`}
        open={!!renameTarget}
        onOk={submitRename}
        onCancel={() => setRenameTarget(null)}
        destroyOnClose
      >
        <Form form={form} layout="vertical">
          <Form.Item
            name="customName"
            label="自定义名称（留空恢复原名）"
            rules={[{ max: 50, message: '名称过长' }]}
          >
            <Input placeholder={renameTarget?.name} allowClear maxLength={50} />
          </Form.Item>
        </Form>
      </Modal>

      <Drawer
        title={`节目单 · ${epgTarget?.customName || epgTarget?.name || ''}`}
        open={!!epgTarget}
        onClose={() => setEpgTarget(null)}
        width={420}
      >
        <DatePicker
          value={epgDate}
          allowClear={false}
          onChange={(d) => {
            if (d && epgTarget) {
              setEpgDate(d);
              loadEpg(epgTarget, d);
            }
          }}
        />
        <div style={{ marginTop: 16 }}>
          {epgLoading ? (
            <Typography.Text type="secondary">加载中…</Typography.Text>
          ) : programs.length === 0 ? (
            <Typography.Text type="secondary">当日无节目单数据</Typography.Text>
          ) : (
            <Timeline
              items={programs.map((p) => ({
                children: (
                  <>
                    <Typography.Text strong>
                      {dayjs.unix(p.start).format('HH:mm')} - {dayjs.unix(p.end).format('HH:mm')}
                    </Typography.Text>
                    <br />
                    {p.name}
                    {p.catchupUrl && (
                      <Tag color="blue" style={{ marginLeft: 8 }}>
                        可回看
                      </Tag>
                    )}
                  </>
                ),
              }))}
            />
          )}
        </div>
      </Drawer>
    </Space>
  );
}
