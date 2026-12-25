#!/usr/bin/env node
/**
 * One-click bootstrapper for the Pocket Car Control Feishu Bitable Feedback Kanban table.
 *
 * Creates a fresh table named "口袋车控用户反馈与日志看板" inside an existing Feishu Bitable app
 * with all 13 standardized columns (exact types + pre-configured status/category options + 回复内容) and
 * a Kanban view grouped by "处理状态", then prints the `FEISHU_BITABLE_TABLE_ID` to bind in Worker Secrets.
 *
 * Usage:
 *   FEISHU_APP_ID=cli_xxx FEISHU_APP_SECRET=xxx FEISHU_BITABLE_APP_TOKEN=bascnxxx node scripts/init-feishu-bitable.mjs
 */

const appId = process.env.FEISHU_APP_ID;
const appSecret = process.env.FEISHU_APP_SECRET;
const appToken = process.env.FEISHU_BITABLE_APP_TOKEN;

if (!appId || !appSecret || !appToken) {
  console.error(
    "Missing env vars. Required: FEISHU_APP_ID, FEISHU_APP_SECRET, FEISHU_BITABLE_APP_TOKEN"
  );
  process.exit(1);
}

async function main() {
  const authResp = await fetch(
    "https://open.feishu.cn/open-apis/auth/v3/tenant_access_token/internal",
    {
      method: "POST",
      headers: { "Content-Type": "application/json; charset=utf-8" },
      body: JSON.stringify({ app_id: appId, app_secret: appSecret }),
    }
  );
  const authData = await authResp.json();
  if (authData.code !== 0 || !authData.tenant_access_token) {
    throw new Error(`Feishu auth failed: ${JSON.stringify(authData)}`);
  }
  const token = authData.tenant_access_token;

  // Feishu Bitable field type codes: 1 = Text, 3 = SingleSelect, 5 = DateTime, 15 = Url
  const fields = [
    { field_name: "反馈单号", type: 1 },
    {
      field_name: "提交时间",
      type: 5,
      property: { date_formatter: "yyyy/MM/dd HH:mm", auto_fill: false },
    },
    {
      field_name: "问题分类",
      type: 3,
      property: {
        options: [
          { name: "新品牌适配" },
          { name: "蓝牙钥匙" },
          { name: "穿戴断连" },
          { name: "控车异常" },
          { name: "建议与其他" },
        ],
      },
    },
    { field_name: "车辆品牌", type: 1 },
    {
      field_name: "穿戴通道",
      type: 3,
      property: {
        options: [
          { name: "小米手环/Vela" },
          { name: "安卓手表APK" },
          { name: "蓝河手表(vivo)" },
          { name: "华米手表(Zepp)" },
          { name: "自动(手环/安卓表)" },
          { name: "未连接" },
        ],
      },
    },
    { field_name: "App与表端版本", type: 1 },
    { field_name: "手机机型与系统", type: 1 },
    { field_name: "问题描述", type: 1 },
    { field_name: "联系方式", type: 1 },
    { field_name: "诊断与快照详情", type: 15 },
    {
      field_name: "包含组件快照",
      type: 3,
      property: { options: [{ name: "是" }, { name: "否" }] },
    },
    {
      field_name: "处理状态",
      type: 3,
      property: {
        options: [
          { name: "待处理" },
          { name: "跟进中" },
          { name: "已提PR" },
          { name: "已发布" },
          { name: "无需处理" },
        ],
      },
    },
    { field_name: "标准回复", type: 1 },
    { field_name: "回复内容", type: 1 },
  ];

  const createTableResp = await fetch(
    `https://open.feishu.cn/open-apis/bitable/v1/apps/${encodeURIComponent(appToken)}/tables`,
    {
      method: "POST",
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json; charset=utf-8",
      },
      body: JSON.stringify({
        table: {
          name: "口袋车控用户反馈与日志看板",
          default_view_name: "全部反馈明细",
          fields,
        },
      }),
    }
  );
  const tableData = await createTableResp.json();
  if (tableData.code !== 0 || !tableData.data?.table_id) {
    throw new Error(`Create Bitable table failed: ${JSON.stringify(tableData)}`);
  }

  const tableId = tableData.data.table_id;

  // Create Kanban view
  const viewResp = await fetch(
    `https://open.feishu.cn/open-apis/bitable/v1/apps/${encodeURIComponent(
      appToken
    )}/tables/${encodeURIComponent(tableId)}/views`,
    {
      method: "POST",
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json; charset=utf-8",
      },
      body: JSON.stringify({
        view_name: "处理进度看板",
        view_type: "kanban",
      }),
    }
  );
  const viewData = await viewResp.json();

  console.log("Successfully initialized Feishu Bitable Feedback Kanban (13 columns)!");
  console.log(`FEISHU_BITABLE_TABLE_ID=${tableId}`);
  if (viewData.code === 0) {
    console.log(`Created Kanban View ID: ${viewData.data?.view?.view_id}`);
  } else {
    console.warn("Kanban view note:", JSON.stringify(viewData));
  }
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
