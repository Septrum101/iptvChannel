import { useCallback, useEffect, useState } from 'react';
import { Card, Select, DatePicker, Table, Tag, Typography, Space, App } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import dayjs, { Dayjs } from 'dayjs';
import { api, AdminChannel, Program, Overview } from '../api';

export default function EpgPage() {
  const [channels, setChannels] = useState<AdminChannel[]>([]);
  const [uuid, setUuid] = useState<string | undefined>();
  const [date, setDate] = useState<Dayjs>(dayjs());
  const [programs, setPrograms] = useState<Program[]>([]);
  const [coverage, setCoverage] = useState<Record<string, number>>({});
  const [loading, setLoading] = useState(false);
  const { message } = App.useApp();

  useEffect(() => {
    api<AdminChannel[]>('/api/admin/channels')
      .then((chs) => {
        setChannels(chs);
        const first = chs.find((c) => c.enabled) ?? chs[0];
        if (first) setUuid(first.uuid);
      })
      .catch((e) => message.error((e as Error).message));
    api<Overview>('/api/admin/overview')
      .then((o) => setCoverage(o.epgCoverage))
      .catch(() => {});
  }, [message]);

  const load = useCallback(
    async (u: string, d: Dayjs) => {
      setLoading(true);
      try {
        const res = await api<{ programs: Program[] }>(
          `/api/admin/epg?uuid=${encodeURIComponent(u)}&date=${d.format('YYYY-MM-DD')}`,
        );
        setPrograms(res.programs ?? []);
      } catch (e) {
        message.error((e as Error).message);
      } finally {
        setLoading(false);
      }
    },
    [message],
  );

  useEffect(() => {
    if (uuid) load(uuid, date);
  }, [uuid, date, load]);

  const columns: ColumnsType<Program> = [
    {
      title: '开始',
      width: 90,
      render: (_, p) => dayjs.unix(p.start).format('HH:mm'),
    },
    {
      title: '结束',
      width: 90,
      render: (_, p) => dayjs.unix(p.end).format('HH:mm'),
    },
    { title: '节目', dataIndex: 'name' },
    {
      title: '回看',
      width: 100,
      render: (_, p) => (p.catchupUrl ? <Tag color="blue">可回看</Tag> : <Tag>—</Tag>),
    },
  ];

  const today = dayjs().format('YYYY-MM-DD');

  return (
    <Space direction="vertical" size="middle" style={{ width: '100%' }}>
      <Card>
        <Space wrap>
          <Select
            showSearch
            optionFilterProp="label"
            placeholder="选择频道"
            style={{ width: 280 }}
            value={uuid}
            onChange={setUuid}
            options={channels.map((ch) => ({
              value: ch.uuid,
              label: `${ch.num ? ch.num + ' · ' : ''}${ch.customName || ch.name}`,
            }))}
          />
          <DatePicker
            value={date}
            allowClear={false}
            onChange={(d) => d && setDate(d)}
            disabledDate={(d) => {
              const key = d.format('YYYY-MM-DD');
              return coverage[key] === undefined && d.isAfter(dayjs(), 'day');
            }}
          />
          {coverage[date.format('YYYY-MM-DD')] === undefined && (
            <Typography.Text type="secondary">当日无缓存数据</Typography.Text>
          )}
        </Space>
      </Card>
      <Table
        rowKey={(p) => `${p.start}-${p.name}`}
        size="middle"
        loading={loading}
        columns={columns}
        dataSource={programs}
        pagination={false}
        rowClassName={(p) =>
          p.date === today && p.start <= dayjs().unix() && p.end > dayjs().unix()
            ? 'epg-now-row'
            : ''
        }
      />
    </Space>
  );
}
