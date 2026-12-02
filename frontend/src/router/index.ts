import { createRouter, createWebHashHistory } from "vue-router";
import { tools } from "../config/workbenchTools";
import WorkbenchView from "../views/WorkbenchView.vue";
export default createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: "/", redirect: "/text" },
    {
      path: `/:tool(${tools.map(({ id }) => id).join("|")})`,
      component: WorkbenchView,
    },
    { path: "/:pathMatch(.*)*", redirect: "/text" },
  ],
});
